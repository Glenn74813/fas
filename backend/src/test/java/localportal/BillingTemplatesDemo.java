package localportal;

import java.util.Map;
import ph.gov.pcso.fas.billing.internal.BillingTemplatesDemoSupport;

/**
 * Increment 94, billing statements (TOR 16.1): two saved bill templates "(demo)"; a monthly kiosk rent schedule made
 * from one, changed once (escalated rent and an end date) with its reason; the penalty rule's later version listing two
 * fees; and a penalty bill with the demand letter fee whose halved penalty was prepared by the billing officer and
 * approved by the billing supervisor before it was finalized; a second penalty whose waiver the supervisor rejected,
 * left for the officer to change and resubmit; and the lessee's statement of account e-mailed. Synthetic amounts, fees
 * and wording.
 */
final class BillingTemplatesDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        new BillingTemplatesDemoSupport(d.ctx()).load(d.user("Bea Billing Officer"), d.user("Bo Billing Supervisor"), d.user("Carla Chief Accountant"),
                d.user("Dante Controller"), d.user("Ivan Config Maker"), d.user("Joy Config Approver"), d.ho(), d.today());
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("bill.content_template", 2, "bill.recurring_change", 1, "bill.charge_adjustment", 2, "bill.statement_mail", 1);
    }
}
