package ph.gov.pcso.fas.workflow.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.WorkflowApi;
import ph.gov.pcso.fas.workflow.WorkflowEvents;

/**
 * The workflow engine against SQL Server: versioned routing under maker-checker, amount-based levels, SoD at
 * action time, delegation, return/reject, escalation and notifications (TOR 1.17-1.18, 8.1; MP §15). Thresholds
 * and document types are synthetic test data.
 */
@Tag("MP-15-01")
@Tag("MP-15-02")
@Tag("MP-15-03")
@Tag("MP-15-05")
@Tag("MP-15-06")
@Tag("MP-15-07")
@Tag("MP-15-09")
class WorkflowIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    WorkflowEngine engine;
    @Autowired
    DefinitionService definitions;
    @Autowired
    DelegationService delegations;
    @Autowired
    EscalationJob escalation;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate tx;
    @MockitoSpyBean
    BusinessClock clock;

    static final String DOC = "TEST_PAYMENT";
    IdentityFixtures fx;
    long initiator, level1, level2, wfAdmin, wfApprover;

    @BeforeEach
    void setUp() {
        fx = new IdentityFixtures(ctx);
        initiator = fx.user("Preparer");
        level1 = fx.user("Dept Manager");
        level2 = fx.user("Finance Head");
        wfAdmin = fx.user("Workflow Admin");
        wfApprover = fx.user("Workflow Approver");
        fx.activeGrant(level1, "CONFIG_APPROVER");   // holds cfg:config:approve: used as step-1 authority below
        fx.activeGrant(level2, "SECURITY_ADMIN");    // holds iam:grant:approve: used as step-2 authority below
        fx.activeGrant(wfAdmin, "WORKFLOW_ADMIN");
        fx.activeGrant(wfApprover, "WORKFLOW_APPROVER");
        tx.executeWithoutResult(s -> jdbc.sql("""
                IF NOT EXISTS (SELECT 1 FROM wf.workflow_definition WHERE document_type = :t)
                INSERT INTO wf.workflow_definition (public_id, document_type, name, row_version) VALUES (NEWID(), :t, N'Test payment', 0)
                """).param("t", DOC).update());
        if (Actors.as(wfAdmin, () -> definitions.list()).stream().filter(d -> d.documentType().equals(DOC)).flatMap(d -> d.versions().stream())
                .noneMatch(v -> v.status().equals("APPROVED"))) {
            var v = Actors.as(wfAdmin, () -> definitions.propose(DOC, LocalDate.now(BusinessClock.BUSINESS_ZONE),
                    "Test routing", List.of(
                            new DefinitionService.StepSpec(1, "Department Manager", "cfg:config:approve", null, null, 4, "aud:audit:read"),
                            new DefinitionService.StepSpec(2, "Finance Head", "iam:grant:approve",
                                    new BigDecimal("100000.00"), null, null, null))));
            Actors.as(wfApprover, () -> definitions.decide(v.id(), true, "ok"));
        }
    }

    private UUID start(BigDecimal amount) {
        var ref = UUID.randomUUID().toString();
        return Actors.as(initiator, () -> tx.execute(s -> engine.start(new WorkflowApi.StartRequest(DOC, ref, "Pay supplier",
                amount, "PHP", null, null, Set.of()))));
    }

    private UUID openTask(UUID instance) {
        return tx.execute(s -> {
            var i = ctx.getBean(WorkflowInstanceRepository.class).findByPublicId(instance).orElseThrow();
            return ctx.getBean(ApprovalTaskRepository.class).findByInstanceIdAndStatus(i.getId(), ApprovalTask.Status.OPEN)
                    .get(0).getPublicId();
        });
    }

    @Test
    void routingChangesNeedASecondPerson_SOD06() {
        var v = Actors.as(wfAdmin, () -> definitions.propose(DOC, LocalDate.now(BusinessClock.BUSINESS_ZONE).plusDays(30),
                "proposal", List.of(new DefinitionService.StepSpec(1, "Only", "cfg:config:approve", null, null, null, null))));
        fx.activeGrant(wfAdmin, "WORKFLOW_APPROVER");
        assertThatThrownBy(() -> Actors.as(wfAdmin, () -> definitions.decide(v.id(), true, null)))
                .isInstanceOf(Errors.SodViolation.class);
    }

    @Test
    void stepsWithUnknownPermissionsOrNoBaseStepAreRejected() {
        assertThatThrownBy(() -> Actors.as(wfAdmin, () -> definitions.propose(DOC, null, "bad", List.of(
                new DefinitionService.StepSpec(1, "Big only", "cfg:config:approve", BigDecimal.TEN, null, null, null),
                new DefinitionService.StepSpec(2, "Typo", "no:such:permission", null, null, null, null)))))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void smallAmountsNeedOneLevelLargeAmountsTwo() {
        var small = start(new BigDecimal("50000.00"));
        Actors.as(level1, () -> engine.act(openTask(small), WorkflowEngine.Action.APPROVE, null));
        assertThat(Actors.as(initiator, () -> engine.instance(small)).status()).isEqualTo("APPROVED");

        var large = start(new BigDecimal("250000.00"));
        Actors.as(level1, () -> engine.act(openTask(large), WorkflowEngine.Action.APPROVE, null));
        assertThat(Actors.as(initiator, () -> engine.instance(large)).status()).isEqualTo("IN_PROGRESS");
        Actors.as(level2, () -> engine.act(openTask(large), WorkflowEngine.Action.APPROVE, "ok"));
        var done = Actors.as(initiator, () -> engine.instance(large));
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(done.history()).extracting(WorkflowEngine.HistoryEntry::actedByName).containsExactly("Dept Manager", "Finance Head");
    }

    @Test
    void theSamePersonCannotApproveTwoLevels_SOD02() {
        fx.activeGrant(level1, "SECURITY_ADMIN"); // now holds both step permissions
        var large = start(new BigDecimal("250000.00"));
        Actors.as(level1, () -> engine.act(openTask(large), WorkflowEngine.Action.APPROVE, null));
        assertThatThrownBy(() -> Actors.as(level1, () -> engine.act(openTask(large), WorkflowEngine.Action.APPROVE, null)))
                .isInstanceOf(Errors.SodViolation.class).hasFieldOrPropertyWithValue("code", "SOD-02");
    }

    @Test
    void theWorkflowAdministratorSeesEveryOpenTaskToReassignIt() {
        var i = start(new BigDecimal("50000.00"));
        var task = openTask(i);
        assertThat(Actors.as(wfAdmin, () -> engine.openTasks())).extracting(WorkflowEngine.TaskView::taskId).contains(task);
        assertThatThrownBy(() -> Actors.as(level1, () -> engine.openTasks())).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void initiatorCannotApproveOwnDocument() {
        fx.activeGrant(initiator, "CONFIG_APPROVER");
        var i = start(BigDecimal.ONE);
        assertThatThrownBy(() -> Actors.as(initiator, () -> engine.act(openTask(i), WorkflowEngine.Action.APPROVE, null)))
                .isInstanceOf(Errors.SodViolation.class).hasFieldOrPropertyWithValue("code", "SOD-01");
    }

    @Test
    void delegateActsForTheDelegatorAndBothAreRecorded() {
        var oic = fx.user("Officer In Charge");
        fx.activeGrant(level1, "ORG_STRUCTURE_ADMIN"); // gives level1 wf:delegation:create
        var today = LocalDate.now(BusinessClock.BUSINESS_ZONE);
        Actors.as(level1, () -> delegations.create(fx.publicId(oic), DOC, today, today.plusDays(7), "On leave"));
        var i = start(BigDecimal.ONE);
        assertThat(Actors.as(oic, () -> engine.myTasks())).extracting(WorkflowEngine.TaskView::actingForName).contains("Dept Manager");
        Actors.as(oic, () -> engine.act(openTask(i), WorkflowEngine.Action.APPROVE, "for DM"));
        var h = Actors.as(initiator, () -> engine.instance(i)).history().get(0);
        assertThat(h.actedByName()).isEqualTo("Officer In Charge");
        assertThat(h.actedForName()).isEqualTo("Dept Manager");
    }

    @Test
    void rejectAndReturnNeedReasonsAndEndTheInstance() {
        var i = start(BigDecimal.ONE);
        assertThatThrownBy(() -> Actors.as(level1, () -> engine.act(openTask(i), WorkflowEngine.Action.REJECT, " ")))
                .isInstanceOf(Errors.RuleViolation.class);
        Actors.as(level1, () -> engine.act(openTask(i), WorkflowEngine.Action.RETURN, "Attach the delivery receipt"));
        assertThat(Actors.as(initiator, () -> engine.instance(i)).status()).isEqualTo("RETURNED");
    }

    @Test
    void ownerModulesCanVetoTheFinalApproval() {
        // A listener that refuses (as GrantService does for SOD-10) rolls back the approval.
        var i = start(BigDecimal.ONE);
        Veto.refuse = true;
        try {
            assertThatThrownBy(() -> Actors.as(level1, () -> engine.act(openTask(i), WorkflowEngine.Action.APPROVE, null)))
                    .hasMessageContaining("veto");
        } finally {
            Veto.refuse = false;
        }
        assertThat(Actors.as(initiator, () -> engine.instance(i)).status()).isEqualTo("IN_PROGRESS");
    }

    @Test
    void overdueTasksEscalateOnceAndNotify() {
        var i = start(BigDecimal.ONE);
        var auditor = fx.user("Escalation Auditor");
        fx.activeGrant(auditor, "AUDITOR"); // holds aud:audit:read, the step's escalation permission
        // 4 working hours (increment 72): a fortnight later is past due whatever the calendar
        org.mockito.Mockito.doReturn(Clock.systemUTC().instant().plus(Duration.ofDays(14))).when(clock).now();
        try {
            assertThat(escalation.escalateOverdue()).isGreaterThanOrEqualTo(1);
            assertThat(escalation.escalateOverdue()).isZero(); // claimed once only
        } finally {
            org.mockito.Mockito.reset(clock);
        }
        // After escalation, escalation-permission holders may act; they were notified.
        assertThat(Actors.as(auditor, () -> engine.myTasks())).extracting(WorkflowEngine.TaskView::instanceId).contains(i);
        var notified = jdbc.sql("""
                SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'TASK_ESCALATED'
                """).param("u", auditor).query(Long.class).single();
        assertThat(notified).isPositive();
    }

    @Test
    void approversAreNotifiedButTheInitiatorIsNot() {
        start(BigDecimal.ONE);
        long toApprover = jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'TASK_PENDING'")
                .param("u", level1).query(Long.class).single();
        long toInitiator = jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'TASK_PENDING'")
                .param("u", initiator).query(Long.class).single();
        assertThat(toApprover).isPositive();
        assertThat(toInitiator).isZero();
    }

    /** Test listener standing in for an owner module that refuses the outcome. */
    @org.springframework.boot.test.context.TestConfiguration
    static class Veto {
        static volatile boolean refuse;

        @EventListener
        void on(WorkflowEvents.InstanceCompleted e) {
            if (refuse && DOC.equals(e.documentType())) {
                throw new Errors.RuleViolation("TEST_VETO", "veto");
            }
        }
    }

    /** SEC-XBRANCH-WF-01 (Inc 166, TOR 1.6): a branch's workflow reader opens its own offices' approvals only; another office's is not found. */
    @Test
    @org.junit.jupiter.api.Tag("TOR-1.6")
    void aBranchOpensItsOwnOfficesApprovalsOnly() {
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var org = new ph.gov.pcso.fas.organization.internal.OrgFixtures(ctx);
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var a = org.unit(chief, "WA" + sfx, ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH);
        var b = org.unit(chief, "WB" + sfx, ph.gov.pcso.fas.accounting.internal.AccountingFixtures.EPOCH);
        var scopes = ctx.getBean(ph.gov.pcso.fas.identity.OrgScopeResolver.class);
        java.util.function.Function<Long, UUID> startAt = unit -> Actors.as(initiator, () -> tx.execute(s -> engine.start(new WorkflowApi.StartRequest(DOC,
                UUID.randomUUID().toString(), "Pay supplier", new BigDecimal("10.00"), "PHP", "OPERATING", unit, Set.of()))));
        var mine = startAt.apply(scopes.idOf(a).orElseThrow());
        var theirs = startAt.apply(scopes.idOf(b).orElseThrow());
        var reader = fx.user("Office A Workflow Admin");
        fx.activeGrant(reader, "WORKFLOW_ADMIN", scopes.idOf(a).orElseThrow(), true);
        assertThat(Actors.as(reader, () -> engine.instance(mine)).instanceId()).isEqualTo(mine);
        assertThatThrownBy(() -> Actors.as(reader, () -> engine.instance(theirs))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(wfAdmin, () -> engine.instance(theirs)).instanceId()).isEqualTo(theirs);
    }
}
