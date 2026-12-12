package ph.gov.pcso.fas.workflow.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.WorkflowApi;

/**
 * Increment 72 (TOR 1.17, 1.18; CL-016): levels by amount band up to the general manager, SLA due times in working hours
 * across a proclaimed holiday, the reminder before the due time, escalation tiers that notify (repeatedly) and reassign,
 * and the SLA report's numbers. Thresholds, hours and the 2031 holiday are synthetic test data.
 */
@Tag("TOR-1.17")
@Tag("TOR-1.18")
class ApprovalMatrixIT extends SqlServerIntegrationTest {

    static final String DOC = "TEST_MATRIX72";
    static final LocalDate HOLIDAY = LocalDate.of(2031, 4, 10); // a Thursday

    @Autowired
    ApplicationContext ctx;
    @Autowired
    WorkflowEngine engine;
    @Autowired
    WorkflowApi workflow;
    @Autowired
    DefinitionService definitions;
    @Autowired
    BusinessCalendar calendar;
    @Autowired
    EscalationJob escalation;
    @Autowired
    SlaReports sla;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TransactionTemplate tx;
    @MockitoSpyBean
    BusinessClock clock;

    long initiator, level1, level2, gm, agm, auditor, wfAdmin, wfApprover;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        initiator = fx.user("Matrix Preparer");
        level1 = user(fx, "Matrix Division Chief", "CONFIG_APPROVER"); // cfg:config:approve
        level2 = user(fx, "Matrix Finance Head", "SECURITY_ADMIN"); // iam:grant:approve
        gm = user(fx, "Matrix General Manager", "GENERAL_MANAGER"); // wf:level:gm
        agm = user(fx, "Matrix AGM", "AGM_CORPORATE"); // wf:level:agm
        auditor = user(fx, "Matrix Auditor", "AUDITOR"); // aud:audit:read: escalation and tier 1
        wfAdmin = user(fx, "Matrix Workflow Admin", "WORKFLOW_ADMIN");
        wfApprover = user(fx, "Matrix Workflow Approver", "WORKFLOW_APPROVER");
        synchronized (ApprovalMatrixIT.class) {
            tx.executeWithoutResult(s -> jdbc.sql("""
                    IF NOT EXISTS (SELECT 1 FROM wf.workflow_definition WHERE document_type = :t)
                    INSERT INTO wf.workflow_definition (public_id, document_type, name, row_version) VALUES (NEWID(), :t, N'Matrix test', 0)
                    """).param("t", DOC).update());
            if (Actors.as(wfAdmin, () -> definitions.list()).stream().filter(d -> d.documentType().equals(DOC)).flatMap(d -> d.versions().stream())
                    .noneMatch(v -> v.status().equals("APPROVED"))) {
                var tiers = List.of(new DefinitionService.TierSpec(1, 12, "NOTIFY", "aud:audit:read", null, 4, null),
                        new DefinitionService.TierSpec(2, 20, "REASSIGN", "wf:level:agm", null, null, null));
                var v = Actors.as(wfAdmin, () -> definitions.propose(DOC, LocalDate.now(BusinessClock.BUSINESS_ZONE), "Matrix test routing", List.of(
                        new DefinitionService.StepSpec(1, "Division chief", "cfg:config:approve", null, null, 8, "aud:audit:read", 75, tiers),
                        new DefinitionService.StepSpec(2, "Finance head", "iam:grant:approve", new BigDecimal("100000.00"), null, 16, null),
                        new DefinitionService.StepSpec(3, "General manager", "wf:level:gm", new BigDecimal("1000000.00"), null, 24, null))));
                assertThat(v.steps().get(0).tierList()).hasSize(2);
                assertThat(v.steps().get(0).reminderPercent()).isEqualTo(75);
                Actors.as(wfApprover, () -> definitions.decide(v.id(), true, "ok"));
            }
            var existing = Actors.as(wfAdmin, () -> calendar.holidays(2031)).stream().filter(h -> h.date().equals(HOLIDAY)).findFirst();
            if (existing.isEmpty()) {
                var h = Actors.as(wfAdmin, () -> calendar.proposeHoliday(new BusinessCalendar.HolidayInput(HOLIDAY, "Test holiday", "REGULAR",
                        "Test proclamation", "Synthetic holiday for the SLA test")));
                fx.activeGrant(wfAdmin, "WORKFLOW_APPROVER"); // may approve holidays, but not the one they proposed
                assertThatThrownBy(() -> Actors.as(wfAdmin, () -> calendar.decideHoliday(h.id(), true, null))).isInstanceOf(Errors.SodViolation.class);
                Actors.as(wfApprover, () -> calendar.decideHoliday(h.id(), true, null));
            } else if (!existing.get().status().equals("APPROVED")) {
                Actors.as(wfApprover, () -> calendar.decideHoliday(existing.get().id(), true, null));
            }
        }
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private String start(BigDecimal amount) {
        var ref = UUID.randomUUID().toString();
        Actors.as(initiator, () -> tx.execute(s -> engine.start(new WorkflowApi.StartRequest(DOC, ref, "Matrix test " + amount, amount, "PHP", null, null,
                Set.of()))));
        return ref;
    }

    private WorkflowApi.OpenStep open(String ref) {
        return Actors.as(initiator, () -> tx.execute(s -> workflow.openStep(DOC, ref))).orElseThrow();
    }

    private void decide(long user, String ref) {
        Actors.as(user, () -> tx.execute(s -> workflow.decide(DOC, ref, true, "ok")));
    }

    private static Instant manila(int month, int day, int hour, int minute) {
        return LocalDateTime.of(2031, month, day, hour, minute).atZone(BusinessClock.BUSINESS_ZONE).toInstant();
    }

    private void at(Instant now) {
        org.mockito.Mockito.doReturn(now).when(clock).now();
    }

    private long escalations(String ref, String kind) {
        return jdbc.sql("""
                SELECT COUNT(*) FROM wf.task_escalation e JOIN wf.approval_task t ON t.id = e.task_id JOIN wf.workflow_instance i ON i.id = t.instance_id
                WHERE i.document_type = :d AND i.document_ref = :r AND e.kind = :k""").param("d", DOC).param("r", ref).param("k", kind)
                .query(Long.class).single();
    }

    @Test
    void levelsFollowTheAmountBands() {
        assertThat(open(start(new BigDecimal("50000.00"))).stepCount()).isEqualTo(1);
        assertThat(open(start(new BigDecimal("500000.00"))).stepCount()).isEqualTo(2);
        var big = start(new BigDecimal("2000000.00"));
        assertThat(open(big).stepCount()).isEqualTo(3);
        decide(level1, big);
        assertThat(open(big).stepName()).isEqualTo("Finance head");
        assertThatThrownBy(() -> decide(gm, big)).isInstanceOfAny(Errors.Forbidden.class, Errors.Conflict.class, Errors.SodViolation.class);
        decide(level2, big);
        assertThat(open(big).approverPermission()).isEqualTo("wf:level:gm");
        decide(gm, big);
        assertThat(new WorkflowFixtures(ctx).instanceStatus(DOC, big)).isEqualTo("APPROVED");
    }

    @Test
    void dueTimesRemindersTiersAndTheSlaReport() {
        try {
            // a level decided within its SLA: opened Wednesday 9:00, decided 10:30 (1.5 working hours)
            at(manila(4, 9, 9, 0));
            var quick = start(BigDecimal.ONE);
            at(manila(4, 9, 10, 30));
            decide(level1, quick);

            // opened Wednesday 16:00 with 8 working hours: Thursday is a holiday, so due Friday 16:00; reminder at 75% (Friday 14:00)
            at(manila(4, 9, 16, 0));
            var slow = start(BigDecimal.ONE);
            assertThat(open(slow).dueAt()).isEqualTo(manila(4, 11, 16, 0));
            var preview = Actors.as(wfAdmin, () -> calendar.preview(manila(4, 9, 16, 0), 8));
            assertThat(preview.dueAt()).isEqualTo(manila(4, 11, 16, 0));
            assertThat(preview.holidaysSkipped()).containsExactly(HOLIDAY);

            at(manila(4, 11, 13, 30));
            escalation.runAll();
            assertThat(escalations(slow, "REMINDER")).isZero();
            at(manila(4, 11, 14, 30));
            escalation.runAll();
            escalation.runAll();
            assertThat(escalations(slow, "REMINDER")).as("reminded once").isEqualTo(1);
            assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'TASK_REMINDER'")
                    .param("u", level1).query(Long.class).single()).isPositive();

            // Monday 11:30 = 12.5 working hours: overdue (escalated once) and tier 1 notifies the auditors
            at(manila(4, 14, 11, 30));
            escalation.runAll();
            assertThat(escalations(slow, "DUE")).isEqualTo(1);
            assertThat(escalations(slow, "TIER")).isEqualTo(1);
            // Tuesday 11:30 = 20.5 hours: tier 1's latest repeat (every 4 hours: its third) and tier 2 reassigns to the AGM
            at(manila(4, 15, 11, 30));
            escalation.runAll();
            escalation.runAll();
            assertThat(escalations(slow, "TIER")).isEqualTo(3);
            assertThat(jdbc.sql("""
                    SELECT e.outcome FROM wf.task_escalation e JOIN wf.approval_task t ON t.id = e.task_id JOIN wf.workflow_instance i ON i.id = t.instance_id
                    WHERE i.document_ref = :r AND e.kind = 'TIER' AND e.tier_no = 2""").param("r", slow).query(String.class).single())
                    .startsWith("Reassigned");
            assertThat(Actors.as(agm, () -> engine.myTasks())).extracting(WorkflowEngine.TaskView::documentRef).contains(slow);
            decide(agm, slow);
            assertThat(new WorkflowFixtures(ctx).instanceStatus(DOC, slow)).isEqualTo("APPROVED");

            // the report: two levels, 1.5 and 20.5 working hours; one within its SLA, one breach (escalated and reminded)
            var r = Actors.as(wfAdmin, () -> sla.report(new SlaReports.Filter(LocalDate.of(2031, 4, 9), LocalDate.of(2031, 4, 15), DOC, null, null, null,
                    SlaReports.GroupBy.STEP)));
            assertThat(r.rows()).singleElement().satisfies(row -> {
                assertThat(row.tasks()).isEqualTo(2);
                assertThat(row.decided()).isEqualTo(2);
                assertThat(row.averageHours()).isEqualByComparingTo("11.00");
                assertThat(row.medianHours()).isEqualByComparingTo("11.00");
                assertThat(row.withSla()).isEqualTo(2);
                assertThat(row.withinSla()).isEqualTo(1);
                assertThat(row.percentWithin()).isEqualByComparingTo("50.0");
                assertThat(row.breaches()).isEqualTo(1);
                assertThat(row.escalated()).isEqualTo(1);
                assertThat(row.reminded()).isEqualTo(1);
            });
            assertThat(r.breaches()).singleElement().satisfies(b -> {
                assertThat(b.documentRef()).isEqualTo(slow);
                assertThat(b.approver()).isEqualTo("Matrix AGM");
            });
            var byApprover = Actors.as(wfAdmin, () -> sla.report(new SlaReports.Filter(LocalDate.of(2031, 4, 9), LocalDate.of(2031, 4, 15), DOC, null,
                    null, null, SlaReports.GroupBy.APPROVER)));
            assertThat(byApprover.rows()).extracting(SlaReports.Row::label).containsExactly("Matrix AGM", "Matrix Division Chief");
            var csv = new String(Actors.as(wfAdmin, () -> sla.csv(new SlaReports.Filter(LocalDate.of(2031, 4, 9), LocalDate.of(2031, 4, 15), DOC, null,
                    null, null, SlaReports.GroupBy.DOCUMENT_TYPE))), java.nio.charset.StandardCharsets.UTF_8);
            assertThat(csv).contains("Matrix test,2,2,0,11.00,11.00,2,1,50.0,1,1,1");
            var xlsx = Actors.as(wfAdmin, () -> sla.xlsx(new SlaReports.Filter(LocalDate.of(2031, 4, 9), LocalDate.of(2031, 4, 15), DOC, null, null, null,
                    null)));
            assertThat(xlsx).startsWith((byte) 'P', (byte) 'K');
            assertThatThrownBy(() -> Actors.as(initiator, () -> sla.report(new SlaReports.Filter(LocalDate.of(2031, 4, 9), LocalDate.of(2031, 4, 15), DOC,
                    null, null, null, null)))).isInstanceOf(Errors.Forbidden.class);
        } finally {
            org.mockito.Mockito.reset(clock);
        }
    }
}
