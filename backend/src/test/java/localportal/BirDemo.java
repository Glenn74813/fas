package localportal;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ph.gov.pcso.fas.accountspayable.internal.ApDemoSupport;
import ph.gov.pcso.fas.billing.internal.BillingDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * BIR registration of the system (RMC 5-2021 Annex B): synthetic taxpayer details and Acknowledgment Certificate for
 * the printouts' header and the invoices' footer, an input VAT rate for the Purchase Journal, the credit and debit note
 * series with notes in each state, and a payee with final tax withheld for BIR Form 2306. All values are demo values.
 */
final class BirDemo implements DemoArea {

    private static final String MAKER = "Ivan Config Maker";
    private static final String CHECKER = "Joy Config Approver";
    private static final String BEA = "Bea Billing Officer";
    private static final String BO = "Bo Billing Supervisor";

    @Override
    public void load(DemoContext d) {
        var cfg = new ConfigTestSupport(d.ctx());
        long maker = d.user(MAKER);
        long checker = d.user(CHECKER);
        var from = d.today().withDayOfYear(1);
        cfg.approved(maker, checker, "bir.taxpayer-name", "Philippine Charity Sweepstakes Office", from);
        cfg.approved(maker, checker, "bir.registered-address", "Sun Plaza Building, 571 Shaw Blvd. (corner Princeton St.), Mandaluyong City, 1552 Metro Manila", from);
        cfg.approved(maker, checker, "bir.tin", "VAT REG TIN 000-000-000-00000 (demo)", from);
        cfg.approved(maker, checker, "bir.acknowledgment-certificate", "AC-DEMO-0000-000000", from);
        cfg.approved(maker, checker, "bir.acknowledgment-date", from.toString(), from);
        cfg.approved(maker, checker, "bir.invoice-series", "EI-OPERATING-" + from.getYear() + "-000001 to EI-OPERATING-" + from.getYear() + "-999999 (demo)", from);
        cfg.approved(maker, checker, "ap.input-vat-rate", "0.12", from);
        for (var s : List.of(new String[] {"BILL_CREDIT_NOTE", "CN"}, new String[] {"BILL_DEBIT_NOTE", "DN"})) {
            cfg.series(maker, checker, s[0], s[0] + " (demo)", s[0], List.of("FUND"), s[1] + "-{FUND}-{YYYY}-{SEQ:6}", from);
        }
        notes(d);
        finalTax(d);
    }

    /** An approved credit note, an approved debit note (billed as a new bill) and a credit note waiting for Demo All Roles. */
    private void notes(DemoContext d) {
        var open = d.jdbc().sql("""
                SELECT TOP 3 b.public_id FROM bill.billing_statement b
                WHERE b.status IN ('FINALIZED', 'SENT', 'PARTIALLY_PAID') AND b.total - b.paid >= 1000 AND b.penalty_of_bill_id IS NULL
                  AND NOT EXISTS (SELECT 1 FROM bill.customer c WHERE c.id = b.customer_id AND c.customer_no = 'CUST-0001')
                ORDER BY b.id DESC""").query(String.class).list(); // not the lessee's bill the penalty test checks
        var billing = new BillingDemoSupport(d.ctx());
        var wf = new WorkflowFixtures(d.ctx());
        long bea = d.user(BEA);
        if (open.size() > 0) {
            var credit = billing.note(bea, "CREDIT", UUID.fromString(open.get(0)), new BigDecimal("500.00"), "Overbilled hours on the service report (demo)");
            wf.approve("BILL_NOTE", credit, d.user(BO));
        }
        if (open.size() > 1) {
            var debit = billing.note(bea, "DEBIT", UUID.fromString(open.get(1)), new BigDecimal("750.00"), "Additional delivery charge agreed (demo)");
            wf.approve("BILL_NOTE", debit, d.user(BO));
        }
        if (open.size() > 2) {
            billing.note(bea, "CREDIT", UUID.fromString(open.get(2)), new BigDecimal("250.00"), "Early payment discount agreed (demo)");
        }
    }

    /** A lessor paid with 20% (demo) final tax withheld, so BIR Form 2306 has a payee. */
    private void finalTax(DemoContext d) {
        var lessor = new ph.gov.pcso.fas.suppliers.internal.SupplierFixtures(d.ctx()).supplier(d.user("Gio Supplier Admin"), d.user("Hana Supplier Approver"),
                "SUP-FT01", "Demo Realty Lessor Inc.", "910203040-00000", "DEMO_FINAL", "20101010");
        var ap = new ApDemoSupport(d.ctx());
        var date = d.today();
        var id = ap.request(d.user("Ria Requisitioner"), "OPERATING", d.ho(), lessor, date, "Venue rental for the planning workshop (demo)", "50202010",
                "Venue rental", "1 day", "20000.00", "SOA-FT-1", "soa-ft-1.txt");
        ap.submitRequest(d.user("Ria Requisitioner"), id);
        ap.approveRequest(d.user("Dina Department Manager"), id);
        var dv = ap.voucherFromRequest(d.user("Olga AP Clerk"), id, date);
        ap.submitVoucher(d.user("Olga AP Clerk"), dv);
        ap.approveVoucher(d.user("Carla Chief Accountant"), dv);
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("bill.adjustment_note", 3, "cfg.config_version", 1);
    }
}
