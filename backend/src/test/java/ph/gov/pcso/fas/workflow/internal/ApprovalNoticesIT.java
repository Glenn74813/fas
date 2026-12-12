package ph.gov.pcso.fas.workflow.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.notifications.internal.NotificationsDemoSupport;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.WorkflowApi;

/**
 * Increment 83 (TOR 8.1): who is told what along an approval. Approvers and their delegates when a task opens, with a
 * link to the task; the person an administrator moves a task from; the initiator at each level passed and at the
 * outcome (with the document's name and the comment); approvers and preparers of records approved outside the task list
 * (a holiday); and the daily summary of what waits, once a day. Synthetic users and document type.
 */
@Tag("MP-15-09")
class ApprovalNoticesIT extends SqlServerIntegrationTest {

    static final String DOC = "TEST_NOTICE83";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    WorkflowEngine engine;
    @Autowired
    DelegationService delegations;
    @Autowired
    BusinessCalendar calendar;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate tx;

    IdentityFixtures fx;
    long initiator, level1, level2, delegate, admin, other2;

    @BeforeEach
    void setUp() {
        fx = new IdentityFixtures(ctx);
        initiator = fx.user("Notice Preparer");
        level1 = fx.user("Notice Level One");
        level2 = fx.user("Notice Level Two");
        other2 = fx.user("Notice Level Two B");
        delegate = fx.user("Notice Delegate");
        admin = fx.user("Notice Workflow Admin");
        fx.activeGrant(level1, "AGM_CORPORATE");     // wf:level:agm: step 1 below (few hold it, so the summary is short)
        fx.activeGrant(level2, "GENERAL_MANAGER");   // wf:level:gm: step 2 below
        fx.activeGrant(other2, "GENERAL_MANAGER");
        fx.activeGrant(admin, "WORKFLOW_ADMIN");
        tx.executeWithoutResult(s -> jdbc.sql("""
                IF NOT EXISTS (SELECT 1 FROM wf.workflow_definition WHERE document_type = :t)
                INSERT INTO wf.workflow_definition (public_id, document_type, name, row_version) VALUES (NEWID(), :t, N'Notice test voucher', 0)
                """).param("t", DOC).update());
        if (jdbc.sql("SELECT COUNT(*) FROM wf.workflow_version v JOIN wf.workflow_definition d ON d.id = v.definition_id WHERE d.document_type = :t AND v.status = 'APPROVED'")
                .param("t", DOC).query(Integer.class).single() == 0) {
            new WorkflowFixtures(ctx).route(ctx, DOC, new Object[] {"Department head", "wf:level:agm", null},
                    new Object[] {"Finance head", "wf:level:gm", null});
        }
    }

    private UUID start(String summary) {
        var ref = UUID.randomUUID().toString();
        return Actors.as(initiator, () -> tx.execute(s -> engine.start(new WorkflowApi.StartRequest(DOC, ref, summary, BigDecimal.TEN, "PHP", null, null, Set.of()))));
    }

    private UUID openTask(UUID instance) {
        return tx.execute(s -> {
            var i = ctx.getBean(WorkflowInstanceRepository.class).findByPublicId(instance).orElseThrow();
            return ctx.getBean(ApprovalTaskRepository.class).findByInstanceIdAndStatus(i.getId(), ApprovalTask.Status.OPEN).get(0).getPublicId();
        });
    }

    private List<String> notices(long user, String category) {
        return jdbc.sql("SELECT subject + '|' + body + '|' + COALESCE(link, '') FROM ntf.notification WHERE recipient_user_id = :u AND category = :c AND channel = 'IN_APP' ORDER BY id")
                .param("u", user).param("c", category).query(String.class).list();
    }

    @Test
    void approversAndDelegatesAreToldWithALinkToTheTask() {
        var today = LocalDate.now(BusinessClock.BUSINESS_ZONE);
        Actors.as(level1, () -> delegations.create(fx.publicId(delegate), DOC, today, today.plusDays(7), "On leave (test)"));
        var instance = start("Voucher 83-A");
        var task = openTask(instance);
        assertThat(notices(level1, "TASK_PENDING")).singleElement().satisfies(n -> {
            assertThat(n).startsWith("Approval needed: Voucher 83-A|Notice test voucher: step \"Department head\"");
            assertThat(n).endsWith("|/tasks?task=" + task);
        });
        assertThat(notices(delegate, "TASK_PENDING")).singleElement().satisfies(n -> assertThat(n).contains("as delegate of Notice Level One"));
        assertThat(notices(initiator, "TASK_PENDING")).isEmpty();
        // the delegate also finds it in the daily summary
        assertThat(engine.pendingApprovals().get(delegate)).extracting(WorkflowApi.PendingApproval::taskId).contains(task);
        assertThat(engine.pendingApprovals().get(delegate)).filteredOn(p -> p.taskId().equals(task)).singleElement()
                .satisfies(p -> assertThat(p.asDelegate()).isTrue());
    }

    @Test
    void theInitiatorFollowsEachLevelAndTheOutcome() {
        var instance = start("Voucher 83-B");
        Actors.as(level1, () -> engine.act(openTask(instance), WorkflowEngine.Action.APPROVE, "fine"));
        assertThat(notices(initiator, "TASK_PROGRESS")).singleElement()
                .satisfies(n -> assertThat(n).startsWith("Approved at level 1 of 2: Voucher 83-B|Notice test voucher: step \"Department head\" was approved by Notice Level One"));
        Actors.as(level2, () -> engine.act(openTask(instance), WorkflowEngine.Action.RETURN, "Attach the contract"));
        assertThat(notices(initiator, "WORKFLOW_OUTCOME")).singleElement().satisfies(n -> {
            assertThat(n).startsWith("Returned for correction: Voucher 83-B|Notice test voucher was returned for correction by Notice Level Two.");
            assertThat(n).contains("Comment: Attach the contract", "Correct it and submit it again", "|/tasks?tab=submissions");
        });
        assertThat(notices(initiator, "TASK_PROGRESS")).as("no progress notice for the last level").hasSize(1);
    }

    @Test
    void thePersonATaskIsMovedFromIsTold() {
        var instance = start("Voucher 83-C");
        Actors.as(level1, () -> engine.act(openTask(instance), WorkflowEngine.Action.APPROVE, null));
        var task = openTask(instance);
        Actors.as(admin, () -> engine.reassign(task, fx.publicId(level2), "Finance head on duty"));
        assertThat(notices(level2, "TASK_REASSIGNED")).as("it came from the pool: nothing moved from anyone").isEmpty();
        Actors.as(admin, () -> engine.reassign(task, fx.publicId(other2), "Level two on leave"));
        assertThat(notices(level2, "TASK_REASSIGNED")).singleElement()
                .satisfies(n -> assertThat(n).contains("no longer waits for you", "Notice Level Two B", "Level two on leave"));
        assertThat(notices(other2, "TASK_PENDING")).anyMatch(n -> n.contains("Voucher 83-C") && n.endsWith("/tasks?task=" + task));
    }

    @Test
    void recordsApprovedOutsideTheTaskListTellApproversAndThePreparer() {
        long calendarManager = fx.user("Notice Calendar Manager");
        fx.activeGrant(calendarManager, "WORKFLOW_ADMIN");
        long calendarApprover = fx.user("Notice Calendar Approver");
        fx.activeGrant(calendarApprover, "WORKFLOW_APPROVER");
        var date = LocalDate.of(2199, 1, 1).plusDays(new java.util.Random().nextInt(360));
        var proposed = Actors.as(calendarManager, () -> calendar.proposeHoliday(new BusinessCalendar.HolidayInput(date, "Test holiday 83",
                "SPECIAL_NON_WORKING", "Test proclamation", "Notification test")));
        assertThat(notices(calendarApprover, "TASK_PENDING")).anyMatch(n -> n.contains("Holiday " + date) && n.endsWith("|/business-calendar"));
        assertThat(notices(calendarManager, "TASK_PENDING")).noneMatch(n -> n.contains("Holiday " + date));
        Actors.as(calendarApprover, () -> calendar.decideHoliday(proposed.id(), false, "Not proclaimed"));
        assertThat(notices(calendarManager, "WORKFLOW_OUTCOME")).anyMatch(n -> n.startsWith("Rejected: Holiday " + date) && n.contains("Comment: Not proclaimed"));
    }

    @Test
    void approversAreToldWhenTheInitiatorCancelsOrTheModuleWithdraws() {
        var today = LocalDate.now(BusinessClock.BUSINESS_ZONE);
        Actors.as(level1, () -> delegations.create(fx.publicId(delegate), DOC, today, today.plusDays(7), "On leave (test)"));
        var instance = start("Voucher 83-E");
        Actors.as(initiator, () -> tx.executeWithoutResult(s -> engine.cancel(instance, "Amount was wrong")));
        assertThat(notices(level1, "TASK_WITHDRAWN")).filteredOn(n -> n.contains("Voucher 83-E")).singleElement().satisfies(n -> {
            assertThat(n).startsWith("Approval withdrawn: Voucher 83-E|Notice test voucher: step \"Department head\" no longer waits");
            assertThat(n).contains("withdrawn by Notice Preparer", "Reason: Amount was wrong");
        });
        assertThat(notices(delegate, "TASK_WITHDRAWN")).filteredOn(n -> n.contains("Voucher 83-E")).singleElement()
                .satisfies(n -> assertThat(n).contains("as delegate of Notice Level One"));
        assertThat(notices(initiator, "TASK_WITHDRAWN")).as("the initiator did it").noneMatch(n -> n.contains("Voucher 83-E"));
        assertThat(notices(initiator, "WORKFLOW_OUTCOME")).noneMatch(n -> n.contains("Voucher 83-E"));

        // the document's module withdraws it (deleted, or changed and submitted again): the approvers of the open level are told
        var ref = UUID.randomUUID().toString();
        Actors.as(initiator, () -> tx.execute(s -> engine.start(new WorkflowApi.StartRequest(DOC, ref, "Voucher 83-F", BigDecimal.TEN, "PHP", null, null, Set.of()))));
        Actors.as(initiator, () -> tx.executeWithoutResult(s -> engine.withdraw(DOC, ref, "The voucher was deleted")));
        assertThat(notices(level1, "TASK_WITHDRAWN")).anyMatch(n -> n.startsWith("Approval withdrawn: Voucher 83-F") && n.contains("Reason: The voucher was deleted"));
    }

    /**
     * The maker-checker approvals of financial reporting and accounting are routed through the workflow engine (each
     * has its approved routing), so their approvers and preparers get the task-list notices above; none needs its own.
     */
    @Test
    void reportingAndAccountingApprovalsAreRoutedThroughTheTaskList() {
        var types = List.of("RPT_STATEMENT", "RPT_GRANT", "RPT_GRANT_INCOME", "RPT_LEAVE_ACCRUAL", "RPT_INCOME_TAX", "RPT_DISCLOSURE", "RPT_NOTE",
                "ACCT_COA_CHANGE", "ACCT_COA_DELETE", "ACCT_COA_SEGMENT", "ACCT_POSTING_RULE", "ACCT_FX_RATE", "ACCT_FX_CURRENCY", "ACCT_FX_REVALUATION",
                "ACCT_ALLOC_RULE", "ACCT_ALLOC_RUN", "ACCT_ALLOC_REVERSE", "ACCT_ALLOC_STAT", "ACCT_ALLOC_STATVAL", "CFG_CHANGE");
        var routed = jdbc.sql("SELECT DISTINCT d.document_type FROM wf.workflow_definition d JOIN wf.workflow_version v ON v.definition_id = d.id"
                + " WHERE v.status = 'APPROVED'").query(String.class).list();
        assertThat(routed).containsAll(types);
    }

    @Test
    void theDailySummaryListsWhatWaitsOnceADay() {
        var instance = start("Voucher 83-D");
        var task = openTask(instance);
        var support = new NotificationsDemoSupport(ctx);
        var day = LocalDate.of(2197, 6, 1).plusDays(new java.util.Random().nextInt(200));
        support.runDigest(day);
        var digest = jdbc.sql("""
                SELECT subject + '|' + body FROM ntf.notification WHERE recipient_user_id = :u AND category = 'APPROVAL_DIGEST' AND channel = 'EMAIL'""")
                .param("u", level1).query(String.class).list();
        assertThat(digest).singleElement().satisfies(d -> {
            assertThat(d).contains("wait", "Notice test voucher: Voucher 83-D (step \"Department head\"");
        });
        assertThat(jdbc.sql("SELECT task_count FROM ntf.digest_run WHERE user_id = :u AND run_date = :d").param("u", level1).param("d", day)
                .query(Integer.class).single()).isPositive();
        support.runDigest(day);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'APPROVAL_DIGEST'").param("u", level1)
                .query(Integer.class).single()).as("once a day").isEqualTo(1);
        assertThat(task).isNotNull();
    }
}
