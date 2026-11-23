package ph.gov.pcso.fas.identity.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.security.AccessGuard;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Role grants end to end: maker-checker, SoD (F §4), scoped access and audit (MP §15, §16; TOR 27.2.10). */
@Tag("MP-15-04")
@Tag("MP-15-10")
@Tag("MP-16.1-01")
class GrantWorkflowIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    GrantService grants;
    @Autowired
    AccessGuard access;
    @Autowired
    JdbcClient jdbc;

    IdentityFixtures fx;
    WorkflowFixtures wf;
    long adminA, adminB, staff;

    @BeforeEach
    void setUp() {
        fx = new IdentityFixtures(ctx);
        wf = new WorkflowFixtures(ctx);
        adminA = fx.user("Admin Alpha");
        adminB = fx.user("Admin Bravo");
        staff = fx.user("Staff Charlie");
        fx.activeGrant(adminA, "SECURITY_ADMIN");
        fx.activeGrant(adminB, "SECURITY_ADMIN");
    }

    private GrantService.GrantSnapshot requestAs(long requester, long grantee, String role) {
        return Actors.as(requester, () -> grants.request(new GrantService.GrantRequest(fx.publicId(grantee), role, null,
                false, null, null, null, "Needs access for testing")));
    }

    @Test
    void requestedAccessIsUsableOnlyAfterIndependentApproval() {
        var req = requestAs(adminA, staff, "AUDITOR");
        assertThat(req.status()).isEqualTo("PENDING_APPROVAL");
        assertThat(Actors.as(staff, () -> access.can("aud:audit:read", AccessGuard.Scope.ANY))).isFalse();

        wf.approve(GrantService.WORKFLOW, req.id(), adminB);
        assertThat(jdbc.sql("SELECT status FROM iam.role_grant WHERE public_id = :id").param("id", req.id().toString())
                .query(String.class).single()).isEqualTo("ACTIVE");
        assertThat(Actors.as(staff, () -> access.can("aud:audit:read", AccessGuard.Scope.ANY))).isTrue();
    }

    @Test
    void requesterCannotApproveTheirOwnRequest_SOD01() {
        var req = requestAs(adminA, staff, "AUDITOR");
        assertThatThrownBy(() -> wf.approve(GrantService.WORKFLOW, req.id(), adminA))
                .isInstanceOf(Errors.SodViolation.class).hasFieldOrPropertyWithValue("code", "SOD-01");
    }

    @Test
    void nobodyApprovesAccessForThemselves_SOD08() {
        var req = requestAs(adminA, adminB, "AUDITOR");
        assertThatThrownBy(() -> wf.approve(GrantService.WORKFLOW, req.id(), adminB))
                .isInstanceOf(Errors.SodViolation.class).hasFieldOrPropertyWithValue("code", "SOD-08");
    }

    @Test
    void toxicRoleCombinationIsBlocked_SOD06() {
        var maker = requestAs(adminA, staff, "CONFIG_MAKER");
        wf.approve(GrantService.WORKFLOW, maker.id(), adminB);
        var approver = requestAs(adminA, staff, "CONFIG_APPROVER");
        assertThatThrownBy(() -> wf.approve(GrantService.WORKFLOW, approver.id(), adminB))
                .isInstanceOf(Errors.SodViolation.class).hasFieldOrPropertyWithValue("code", "SOD-06");
    }

    @Test
    void blockedApprovalsAreAuditedEvenThoughTheyRollBack() {
        var req = requestAs(adminA, staff, "AUDITOR");
        assertThatThrownBy(() -> wf.approve(GrantService.WORKFLOW, req.id(), adminA));
        // The requester's attempt is refused by the workflow engine (initiator cannot act) and audited.
        var denials = jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'TASK_ACTION_BLOCKED' AND transaction_ref = :ref")
                .param("ref", GrantService.WORKFLOW + ":" + req.id()).query(Long.class).single();
        assertThat(denials).isEqualTo(1);
    }

    @Test
    void databaseRejectsSelfApprovalEvenIfTheApplicationCheckIsBypassed() {
        var req = requestAs(adminA, staff, "AUDITOR");
        assertThatThrownBy(() -> jdbc.sql("""
                UPDATE iam.role_grant SET status = 'ACTIVE', decided_by = requested_by, decided_at = SYSUTCDATETIME()
                WHERE public_id = :id""").param("id", req.id().toString()).update())
                .hasMessageContaining("ck_rg_sod01_not_requester");
    }

    @Test
    void revokedAccessStopsToday() {
        var req = requestAs(adminA, staff, "AUDITOR");
        wf.approve(GrantService.WORKFLOW, req.id(), adminB);
        Actors.as(adminA, () -> grants.revoke(req.id(), "Transferred"));
        assertThat(Actors.as(staff, () -> access.can("aud:audit:read", AccessGuard.Scope.ANY))).isFalse();
    }

    @Test
    void usersWithoutPermissionAreForbiddenAndTheAttemptIsAudited() {
        assertThatThrownBy(() -> requestAs(staff, staff, "SECURITY_ADMIN")).isInstanceOf(Errors.Forbidden.class);
        var denied = jdbc.sql("""
                SELECT COUNT(*) FROM aud.audit_event WHERE action = 'ACCESS_DENIED' AND actor_user_id = :u AND outcome = 'DENIED'
                """).param("u", staff).query(Long.class).single();
        assertThat(denied).isPositive();
    }

    @Test
    void grantsCannotHaveExpiredAlready() {
        assertThatThrownBy(() -> Actors.as(adminA, () -> grants.request(new GrantService.GrantRequest(fx.publicId(staff),
                "AUDITOR", null, false, null, LocalDate.now().minusDays(10), LocalDate.now().minusDays(5), "late"))))
                .isInstanceOf(Errors.RuleViolation.class);
    }
}
