package localportal;

import java.util.Map;
import ph.gov.pcso.fas.billing.internal.BillingTestSupport;
import ph.gov.pcso.fas.documents.internal.TemplateDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Increment 74, template approval and version control (TOR 1.22; MP-13.1-03). On top of the sample templates approved
 * by the foundation: the Journal Entry Voucher has a second version scheduled for a month from today; the transmittal
 * slip has a second version in force and a restore of its first version waiting for approval; the e-invoice template
 * has a second version (the first superseded, kept with the e-invoices issued under it) and the e-receipt a version
 * scheduled for next month; the collection letter templates have a later version scheduled. Each version is proposed
 * by one demo user and approved by another. Wording marked "(demo)" is not PCSO's.
 */
final class TemplatesDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        long ivan = d.user("Ivan Config Maker");
        long joy = d.user("Joy Config Approver");
        var later = d.today().plusDays(30);
        var docs = new TemplateDemoSupport(d.ctx());
        docs.approvedVersion(ivan, joy, "JOURNAL_ENTRY_VOUCHER", body -> body + "\n<p style=\"font-size:9px\">Format per PCSO memo on JEV signatories (demo)</p>",
                "Adds the memo reference under the signatures, from next month (demo)", later);
        var slip = docs.approvedVersion(ivan, joy, "TRANSMITTAL_SLIP", body -> body + "\n<p style=\"font-size:9px\">Received by the COA auditor's office (demo)</p>",
                "Adds the receiving line for the COA auditor (demo)", null);
        docs.restorePending(ivan, "TRANSMITTAL_SLIP", slip - 1, "The receiving line is kept in the logbook instead (demo)", null);

        new BillingTestSupport(d.ctx()).demoTemplateHistory(d.user("Bea Billing Officer"), d.user("Bo Billing Supervisor"), later);

        var letters = d.bean(ConfigLookup.class).effective("ar.letter-templates", d.today());
        letters.ifPresent(v -> new ConfigTestSupport(d.ctx()).approved(ivan, joy, "ar.letter-templates", v.value(), later));
    }

    @Override
    public Map<String, Integer> expected() {
        // the sample templates (docs/samples/coa-templates) plus the four versions above; three billing kinds plus two later versions
        return Map.of("doc.template_version", 85, "bill.template", 5);
    }
}
