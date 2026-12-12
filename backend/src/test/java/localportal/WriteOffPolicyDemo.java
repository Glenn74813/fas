package localportal;

import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountsreceivable.internal.WriteOffDemoSupport;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 160, the editable write-off policy (demo values for PCSO to confirm):
 * <ul>
 * <li>the posting rules of write-offs and recoveries (AR_WRITE_OFF: ALLOWANCE per kind of debtor, RECOVERY_INCOME,
 * COLLECTION) and the write-off policy approved six months ago as the COA Circular No. 2016-005 placeholder;</li>
 * <li>other receivables of three former concessionaires brought forward from 2012-2014 with their allowance;</li>
 * <li>WOR-…-0001 approved by the AR Supervisor and the Chief Accountant, COA's decision recorded and posted, with a
 * recovery of 5,000 approved and posted;</li>
 * <li>WOR-…-0002 refused for missing documents (still a draft, with what is missing);</li>
 * <li>WOR-…-0003 above P100,000, approved by the AR Supervisor and waiting for the Chief Accountant.</li>
 * </ul>
 * Loaded once: skipped when write-off requests exist.
 */
final class WriteOffPolicyDemo implements DemoArea {

    @Override
    public void load(DemoContext d) {
        if (d.jdbc().sql("SELECT COUNT(*) FROM ar.writeoff_request").query(Integer.class).single() > 0) {
            return;
        }
        var today = d.today();
        long carla = d.user("Carla Chief Accountant");
        long dante = d.user("Dante Controller");
        long wes = d.user("Wes AR Accountant");
        long xia = d.user("Xia AR Supervisor");
        var acct = new AccountingFixtures(d.ctx());
        acct.rule(carla, dante, "AR_WRITE_OFF", "ALLOWANCE", null, null, "10301262");
        acct.rule(carla, dante, "AR_WRITE_OFF", "ALLOWANCE", null, "EMPLOYEE", "10399022");
        acct.rule(carla, dante, "AR_WRITE_OFF", "ALLOWANCE", null, "CUSTOMER", "10301012");
        acct.rule(carla, dante, "AR_WRITE_OFF", "ALLOWANCE", null, "OTHER", "10399992");
        acct.rule(carla, dante, "AR_WRITE_OFF", "RECOVERY_INCOME", null, null, "40602010");
        acct.rule(carla, dante, "AR_WRITE_OFF", "COLLECTION", null, null, "10101010"); // cash with the collecting officer until deposited
        new ConfigTestSupport(d.ctx()).approved(d.user("Ivan Config Maker"), d.user("Joy Config Approver"), WriteOffDemoSupport.POLICY_KEY,
                WriteOffDemoSupport.PLACEHOLDER, today.withDayOfMonth(1).minusMonths(6));

        // receivables of former concessionaires carried since 2012-2014, fully provided for in earlier years
        d.post("Carla Chief Accountant", "DEMO-WO-OTHER-AR", today, "Other receivables brought forward from 2012-2014 (demo)", "10399990", "30101020", "295000.00");
        d.post("Carla Chief Accountant", "DEMO-WO-ALLOWANCE", today, "Allowance for impairment provided in earlier years (demo)", "30101020", "10399992", "295000.00");

        var wo = new WriteOffDemoSupport(d.ctx());
        var wf = new WorkflowFixtures(d.ctx());
        // 1. approved, COA's decision recorded, posted; then partly recovered
        var first = wo.draft(wes, "OTHER", "000-111-222-000", "Sunrise Canteen Services (demo)", d.ho(), "PRESCRIBED",
                "Space rental and utilities of 2012-2013 unpaid; last payment on 15 May 2014; demand letters of 2014 and 2016 unanswered; the Legal "
                        + "Department finds the claim prescribed (demo)",
                List.of(new WriteOffDemoSupport.Line("BS-2012-0331", "Space rental, Jan-Mar 2012 (demo)", "OPERATING", "10399990",
                                java.time.LocalDate.of(2012, 3, 31), java.time.LocalDate.of(2014, 5, 15), "28500.00"),
                        new WriteOffDemoSupport.Line("BS-2013-0228", "Utilities, Jan-Feb 2013 (demo)", "OPERATING", "10399990",
                                java.time.LocalDate.of(2013, 2, 28), java.time.LocalDate.of(2014, 5, 15), "16500.00")));
        wo.file(wes, first, "Subsidiary ledger and schedule of the account", "Copies of demand letters", "Legal opinion that the claim has prescribed");
        submitted(wo.submit(wes, first));
        wf.approve(WriteOffDemoSupport.WORKFLOW, first, xia);
        wf.approve(WriteOffDemoSupport.WORKFLOW, first, carla);
        wo.coaDecision(carla, first, true, "COA-ATL-2026-031 (demo)", today, "Approved by the Audit Team Leader and Supervising Auditor (demo)");
        var recovery = wo.recover(wes, first, "5000.00", today, "OR-DEMO-000101 (demo)", "Partial payment by the former owner after the write-off (demo)");
        wf.approve(WriteOffDemoSupport.RECOVERY_WORKFLOW, recovery, xia);

        // 2. refused for missing documents: stays a draft listing what to add
        var second = wo.draft(wes, "OTHER", "000-333-444-000", "Northpoint Vending Corp. (demo)", d.ho(), "CANNOT_LOCATE",
                "Vending concession fees of 2013 unpaid; the company's office closed in 2014 (demo)",
                List.of(new WriteOffDemoSupport.Line("BS-2013-0930", "Vending concession fee, Q3 2013 (demo)", "OPERATING", "10399990",
                        java.time.LocalDate.of(2013, 9, 30), null, "12000.00")));
        wo.file(wes, second, "Subsidiary ledger and schedule of the account");
        if (wo.submit(wes, second) == null) {
            throw new IllegalStateException("The demo request without its documents was not refused");
        }

        // 3. above P100,000: four levels; the AR Supervisor approved, the Chief Accountant is next
        var third = wo.draft(wes, "OTHER", "000-555-666-000", "Harbor Lights Trading (demo)", d.ho(), "NO_DOCUMENTS",
                "Ticket printing materials advanced in 2012; the contract and delivery records were lost in the 2014 flood (demo)",
                List.of(new WriteOffDemoSupport.Line("ADV-2012-014", "Advance for printing materials (demo)", "OPERATING", "10399990",
                        java.time.LocalDate.of(2012, 8, 20), java.time.LocalDate.of(2013, 1, 10), "238000.00")));
        wo.file(wes, third, "Subsidiary ledger and schedule of the account", "Certification that the records cannot be found");
        submitted(wo.submit(wes, third));
        wf.approve(WriteOffDemoSupport.WORKFLOW, third, xia);
    }

    private static void submitted(String refusal) {
        if (refusal != null) {
            throw new IllegalStateException("Demo write-off request refused: " + refusal);
        }
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("ar.writeoff_request", 3, "ar.writeoff_request_line", 4, "ar.writeoff_recovery", 1);
    }
}
