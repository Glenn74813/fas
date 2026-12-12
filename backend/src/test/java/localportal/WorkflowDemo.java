package localportal;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import ph.gov.pcso.fas.accounting.internal.SubmittedJournalSupport;
import ph.gov.pcso.fas.workflow.internal.ApprovalMatrixDemoSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 72, the approval matrix and SLA (TOR 1.17, 1.18, 23.4; CL-016):
 * <ul>
 * <li>the business calendar: the regular holidays and special non-working days of 2026 (Proclamation No. 1006, s. 2025)
 * and 2027 (Proclamation No. 1427, s. 2026), approved by a second person, and a work suspension waiting for approval;</li>
 * <li>the baseline approval matrix seeded by V9_2 for PCSO's approval, put in force for the demo: up to the General
 * Manager by amount band, SLA in working hours, reminders at 75% and escalation tiers (the seeded proposals stay pending
 * for 1 January 2027);</li>
 * <li>journals that show it: one of 1.5 million approved at its first level and waiting for the Finance Head; one
 * waiting past its SLA (reminded, escalated, its tier fired); one returned after its due time (a breach in the SLA
 * report).</li>
 * </ul>
 * Loaded last: the other areas' documents were routed before the matrix took effect.
 */
final class WorkflowDemo implements DemoArea {

    static final String P2026 = "Proclamation No. 1006, s. 2025";
    static final String P2027 = "Proclamation No. 1427, s. 2026";

    /** Date, name, kind (R regular, S special non-working), proclamation. */
    static final List<String[]> HOLIDAYS = List.of(
            h("2026-01-01", "New Year's Day", "R", P2026), h("2026-02-17", "Chinese New Year", "S", P2026),
            h("2026-04-02", "Maundy Thursday", "R", P2026), h("2026-04-03", "Good Friday", "R", P2026),
            h("2026-04-04", "Black Saturday", "S", P2026), h("2026-04-09", "Araw ng Kagitingan", "R", P2026),
            h("2026-05-01", "Labor Day", "R", P2026), h("2026-06-12", "Independence Day", "R", P2026),
            h("2026-08-21", "Ninoy Aquino Day", "S", P2026), h("2026-08-31", "National Heroes Day", "R", P2026),
            h("2026-11-01", "All Saints' Day", "S", P2026), h("2026-11-02", "All Souls' Day", "S", P2026),
            h("2026-11-30", "Bonifacio Day", "R", P2026), h("2026-12-08", "Feast of the Immaculate Conception of Mary", "S", P2026),
            h("2026-12-24", "Christmas Eve", "S", P2026), h("2026-12-25", "Christmas Day", "R", P2026),
            h("2026-12-30", "Rizal Day", "R", P2026), h("2026-12-31", "Last Day of the Year", "S", P2026),
            h("2027-01-01", "New Year's Day", "R", P2027), h("2027-02-06", "Chinese New Year", "S", P2027),
            h("2027-03-25", "Maundy Thursday", "R", P2027), h("2027-03-26", "Good Friday", "R", P2027),
            h("2027-03-27", "Black Saturday", "S", P2027), h("2027-04-09", "Araw ng Kagitingan", "R", P2027),
            h("2027-05-01", "Labor Day", "R", P2027), h("2027-06-12", "Independence Day", "R", P2027),
            h("2027-08-21", "Ninoy Aquino Day", "S", P2027), h("2027-08-30", "National Heroes Day", "R", P2027),
            h("2027-11-01", "All Saints' Day", "S", P2027), h("2027-11-02", "All Souls' Day", "S", P2027),
            h("2027-11-30", "Bonifacio Day", "R", P2027), h("2027-12-08", "Feast of the Immaculate Conception of Mary", "S", P2027),
            h("2027-12-24", "Christmas Eve", "S", P2027), h("2027-12-25", "Christmas Day", "R", P2027),
            h("2027-12-30", "Rizal Day", "R", P2027), h("2027-12-31", "Last Day of the Year", "S", P2027));

    private static String[] h(String date, String name, String kind, String authority) {
        return new String[] {date, name, kind, authority};
    }

    @Override
    public void load(DemoContext d) {
        long ana = d.user("Ana Administrator");
        long wally = d.user("Wally Workflow Approver");
        var matrix = new ApprovalMatrixDemoSupport(d.ctx());
        for (var h : HOLIDAYS) {
            matrix.holiday(ana, wally, LocalDate.parse(h[0]), h[1], h[2].equals("R") ? "REGULAR" : "SPECIAL_NON_WORKING", h[3]);
        }
        matrix.pendingHoliday(ana, LocalDate.of(2027, 7, 15), "Work suspension, typhoon (demo)", "WORK_SUSPENSION",
                "Memorandum Circular (demo)", "Government work suspended in Metro Manila (demo)");
        matrix.activateBaseline(ana, wally, d.today());

        long ben = d.user("Ben Accountant");
        long carla = d.user("Carla Chief Accountant");
        var journals = new SubmittedJournalSupport(d.ctx());
        var workflow = SubmittedJournalSupport.workflow();
        var fx = new WorkflowFixtures(d.ctx());
        // above the Finance Head's band: approved at the first level, waiting for the second (Dante Controller)
        var big = journals.submitted(ben, d.today(), d.ho(), "50299990", "10102020", "1500000.00",
                "Accrual of utilities, Head Office, two approval levels (demo)");
        fx.approve(workflow, big, carla);
        // waiting eight days at its first level: reminded, escalated at the due time, its escalation tier fired
        var slow = journals.submitted(ben, d.today(), d.ho(), "50299990", "10102020", "900000.00",
                "Reclassification of supplies expense, waiting past its SLA (demo)");
        matrix.backdate(workflow, slow, 8);
        // returned after its due time: a breach in the SLA report
        var late = journals.submitted(ben, d.today(), d.ho(), "50299990", "10102020", "250000.00",
                "Adjustment of accrued expenses, returned after its SLA (demo)");
        matrix.backdate(workflow, late, 5);
        fx.reject(workflow, late, carla, "Supporting documents missing (demo)");
        matrix.runEscalations();
    }

    @Override
    public Map<String, Integer> expected() {
        return Map.of("wf.business_holiday WHERE status = 'APPROVED'", HOLIDAYS.size(),
                "wf.business_holiday WHERE status = 'PENDING_APPROVAL'", 1,
                "wf.workflow_version WHERE status = 'APPROVED' AND proposal_reason LIKE '%in force for the demo (demo)%'", 15,
                "wf.escalation_tier", 44,
                "wf.task_escalation WHERE kind = 'REMINDER'", 1,
                "wf.task_escalation WHERE kind = 'DUE'", 1,
                "wf.task_escalation WHERE kind = 'TIER'", 1);
    }
}
