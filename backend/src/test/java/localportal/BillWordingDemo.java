package localportal;

import java.util.Map;
import ph.gov.pcso.fas.billing.internal.BillWordingDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 94, TOR 16.4 and 16.5: PCSO's default collection instructions (demo wording), the demo lessee's own
 * instructions, and a function-hall bill with a long narrative whose wording was revised once (printed as a revised
 * copy). Wording marked "(demo)" is not PCSO's.
 */
final class BillWordingDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        long bea = d.user("Bea Billing Officer");
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), "bill.collection-instructions", """
                Pay at the PCSO Main Office cashier, 8:00 AM to 4:00 PM on working days, or online through the payment link in the e-mailed bill (demo).
                Checks payable to the Philippine Charity Sweepstakes Office. Quote the bill number on every payment.
                Questions: Billing Section, local 1234 (demo).""", d.today());
        var support = new BillWordingDemoSupport(d.ctx());
        support.customerInstructions(bea, "CUST-0001", """
                Deposit to PCSO's Land Bank account 0000-0000-00 (demo) and e-mail the deposit slip to billing@demo.invalid,
                or pay at the Main Office cashier. Rent is due on the 15th of each month under lease LC-DEMO-01 (demo).""");
        support.revisedBill(bea, "CUST-0001", d.ho(), d.today(), "Function hall rental, annual planning seminar (demo)",
                "The lessee confirmed 65 participants, not 60 (demo)");
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("bill.bill_revision", 1);
    }
}
