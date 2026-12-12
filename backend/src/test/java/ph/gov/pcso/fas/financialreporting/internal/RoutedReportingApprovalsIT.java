package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 72 (TOR 1.17, 1.18): disclosures and statement notes are approved through the workflow engine; the
 * "Approve" button and the task list act on the same level, a refusal leaves the draft to correct, a change submits it
 * again and a deletion withdraws it. The PFRS valuations follow the same path (PfrsTestSupport, PfrsMeasurementIT).
 */
@Tag("TOR-1.17")
@Tag("TOR-1.18")
class RoutedReportingApprovalsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    Disclosures disclosures;
    @Autowired
    StatementNotes notes;
    @Autowired
    JdbcClient jdbc;

    @Test
    void disclosuresAndNotesGoThroughTheWorkflow() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        var controller = fx.user("Controller");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var wf = new WorkflowFixtures(ctx);
        int year = 2187;

        // saving starts the approval; the controller's button decides the open level and completes it
        var d = Actors.as(chief, () -> disclosures.create(input(year, "Pending case (demo)", "500000.00")));
        assertThat(wf.instanceStatus(FrApprovals.DISCLOSURE, d.id())).isEqualTo("IN_PROGRESS");
        assertThatThrownBy(() -> Actors.as(chief, () -> disclosures.approve(d.id()))).isInstanceOfAny(Errors.SodViolation.class, Errors.Forbidden.class);
        assertThat(Actors.as(controller, () -> disclosures.approve(d.id())).status()).isEqualTo("APPROVED");
        assertThat(wf.instanceStatus(FrApprovals.DISCLOSURE, d.id())).isEqualTo("APPROVED");

        // refused in the task list: the disclosure stays a draft; changed, it is submitted again
        var e = Actors.as(chief, () -> disclosures.create(input(year, "Another case (demo)", "75000.00")));
        wf.reject(FrApprovals.DISCLOSURE, e.id(), controller, "Give the lawyer's assessment");
        assertThat(wf.instanceStatus(FrApprovals.DISCLOSURE, e.id())).isEqualTo("REJECTED");
        assertThat(one(chief, year, e.id()).status()).isEqualTo("DRAFT");
        Actors.as(chief, () -> disclosures.update(e.id(), input(year, "Another case, assessed (demo)", "80000.00")));
        assertThat(wf.instanceStatus(FrApprovals.DISCLOSURE, e.id())).isEqualTo("IN_PROGRESS");
        // approved from the task list, the disclosure is approved by the same rules
        wf.approve(FrApprovals.DISCLOSURE, e.id(), controller);
        var approved = one(chief, year, e.id());
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.approvedBy()).isNotBlank();

        // a deleted draft's approval is withdrawn
        var f = Actors.as(chief, () -> disclosures.create(input(year, "Withdrawn case (demo)", "1000.00")));
        Actors.as(chief, () -> {
            disclosures.delete(f.id());
            return null;
        });
        assertThat(wf.instanceStatus(FrApprovals.DISCLOSURE, f.id())).isEqualTo("CANCELLED");

        // a statement note, approved from the task list
        var n = Actors.as(chief, () -> notes.create(new StatementNotes.NoteInput(year, 41, "Routed note (demo)", "Text of the note (demo)", List.of(), null)));
        assertThat(wf.instanceStatus(FrApprovals.NOTE, n.id())).isEqualTo("IN_PROGRESS");
        wf.approve(FrApprovals.NOTE, n.id(), controller);
        assertThat(Actors.as(chief, () -> notes.list(year)).stream().filter(x -> x.id().equals(n.id())).findFirst().orElseThrow().status())
                .isEqualTo("APPROVED");
    }

    private Disclosures.DisclosureView one(long user, int year, java.util.UUID id) {
        return Actors.as(user, () -> disclosures.list(year)).stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow();
    }

    private static Disclosures.DisclosureInput input(int year, String title, String amount) {
        return new Disclosures.DisclosureInput(year, "PROVISION", title, "Details (demo)", null, null, new BigDecimal(amount), null, null, null, null);
    }
}
