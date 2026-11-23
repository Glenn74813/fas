package ph.gov.pcso.fas.organization.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
 * The import pipeline end to end with the org-unit type: upload → validation → approval by someone else →
 * all-or-nothing commit → reconciliation; duplicates and errors block submission (MP §18, TOR 27.5.7-27.5.9).
 */
@Tag("MP-18-01")
@Tag("MP-18-04")
@Tag("MP-18-05")
@Tag("MP-18-06")
@Tag("MP-18-07")
@Tag("MP-18-08")
@Tag("TOR-1.3")
class OrgUnitImportIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JdbcClient jdbc;

    long uploader, approver;
    String sfx;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        uploader = fx.user("Uploader");
        approver = fx.user("Org Approver");
        fx.activeGrant(uploader, "ORG_STRUCTURE_ADMIN");
        fx.activeGrant(approver, "ORG_STRUCTURE_ADMIN");
        sfx = Long.toString(System.nanoTime() % 100000);
    }

    private ph.gov.pcso.fas.imports.internal.ImportTestSupport.Job upload(String csv) {
        return Actors.as(uploader, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "ORG_UNITS",
                "units-" + UUID.randomUUID() + ".csv", new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
    }

    private String file(String... rows) {
        return "code,name,unit_type,parent_code,effective_from,reason\n" + String.join("\n", rows) + "\n";
    }

    @Test
    void cleanFileCommitsAfterApprovalIncludingInFileParents() {
        var from = LocalDate.now().minusDays(1);
        var job = upload(file("HQ" + sfx + ",Head Office,HEAD_OFFICE,," + from + ",setup",
                "VIS" + sfx + ",Visayas Department,DEPARTMENT,HQ" + sfx + "," + from + ",setup",
                "CEB" + sfx + ",Cebu Branch,BRANCH,VIS" + sfx + "," + from + ",setup"));
        assertThat(job.status()).isEqualTo("VALIDATED");
        Actors.as(uploader, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id()));

        // The uploader cannot approve their own upload.
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve("IMPORT_ORG_UNITS", job.id(), uploader))
                .isInstanceOf(Errors.SodViolation.class);
        new WorkflowFixtures(ctx).approve("IMPORT_ORG_UNITS", job.id(), approver);

        var status = jdbc.sql("SELECT status, committed_rows FROM imp.import_job WHERE public_id = :id").param("id", job.id().toString())
                .query((rs, n) -> rs.getString(1) + ":" + rs.getInt(2)).single();
        assertThat(status).isEqualTo("COMMITTED:3");
        var parent = jdbc.sql("""
                SELECT p.code FROM org.org_unit_version v JOIN org.org_unit u ON u.id = v.org_unit_id
                JOIN org.org_unit p ON p.id = v.parent_unit_id WHERE u.code = :c""").param("c", "CEB" + sfx)
                .query(String.class).single();
        assertThat(parent).isEqualTo("VIS" + sfx);
    }

    @Test
    void filesWithErrorsCannotBeSubmittedAndListEveryProblem() {
        var job = upload(file("BAD" + sfx + ",Bad,NOT_A_TYPE,,2027-01-01,x",
                "B2" + sfx + ",No parent,BRANCH,MISSING" + sfx + ",2027-01-01,x",
                "B3" + sfx + ",Bad date,BRANCH,,15/01/2027,x"));
        assertThat(job.status()).isEqualTo("HAS_ERRORS");
        assertThat(job.invalidRows()).isEqualTo(3);
        assertThatThrownBy(() -> Actors.as(uploader, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id())))
                .isInstanceOf(Errors.Conflict.class);
        var report = Actors.as(uploader, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.errors(ctx, job.id()));
        assertThat(report).contains("Unknown unit_type").contains("does not exist").contains("yyyy-mm-dd");
    }

    @Test
    void existingCodesAreDuplicatesAndTheSameFileCannotBeSubmittedTwice() {
        var from = LocalDate.now().minusDays(1);
        var csv = file("DUP" + sfx + ",Dup Office,HEAD_OFFICE,," + from + ",x");
        var first = upload(csv);
        Actors.as(uploader, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, first.id()));
        assertThatThrownBy(() -> upload(csv)).isInstanceOf(Errors.Conflict.class)
                .hasFieldOrPropertyWithValue("code", "DUPLICATE_FILE");
        new WorkflowFixtures(ctx).approve("IMPORT_ORG_UNITS", first.id(), approver);

        var again = upload(file("DUP" + sfx + ",Dup Office again,HEAD_OFFICE,," + from + ",y"));
        assertThat(again.status()).isEqualTo("HAS_ERRORS");
        assertThat(again.duplicateRows()).isEqualTo(1);
    }

    @Test
    void uploadingNeedsTheTypesPermission() {
        var outsider = new IdentityFixtures(ctx).user("Outsider");
        assertThatThrownBy(() -> Actors.as(outsider, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx,
                "ORG_UNITS", "x.csv", new ByteArrayInputStream("code\n".getBytes()))))
                .isInstanceOf(Errors.Forbidden.class);
    }
}
