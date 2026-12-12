package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.financialreporting.internal.PfrsTestSupport;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Upload controls (TOR 1.19) on SQL Server: declared control figures (row count, control total for financial uploads,
 * hash total), the master file compared with the records on file (unchanged rows are duplicates, changed ones keep their
 * before values), the reconciliation of every upload after commit with its exceptions, and the leave credits loaded
 * through the pipeline. Agencies, employees and amounts are synthetic test data.
 */
@Tag("TOR-1.19")
class UploadControlsIT extends ArItBase {

    static final String AGENTS = "agency_code,agency_name,branch_code,agent_type,bond_type,bond_amount,bond_expiry,insurance_claims_amount,"
            + "agreement_expiry,address,email,contact_no,status";

    private String agentRow(String code, String name) {
        return code + "," + name + "," + branchCode + ",INDIVIDUAL,,,,,,Test address,,,";
    }

    private ImportTestSupport.Job commit(long uploader, String workflow, ImportTestSupport.Job job) {
        assertThat(job.status()).as(() -> Actors.as(uploader, () -> ImportTestSupport.errors(ctx, job.id()))).isEqualTo("VALIDATED");
        Actors.as(uploader, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve(workflow, job.id(), arSup);
        return job;
    }

    @Test
    void theAgentMasterFileKeepsBeforeValuesAndSkipsUnchangedAgents() {
        var code = "AG" + sfx;
        var first = upload(arAcct, "AGENT_MASTER", AGENTS, agentRow(code, "Agency One (synthetic)"));
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.rows(ctx, first.id()))).singleElement().satisfies(r -> {
            assertThat(r.change()).isEqualTo("NEW");
            assertThat(r.before()).isNull();
        });
        commit(arAcct, "IMPORT_AGENT_MASTER", first);
        var c1 = Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, first.id()));
        assertThat(c1.reconciliation()).isEqualTo("MATCHED");
        assertThat(c1.reconciledRows()).isEqualTo(1);

        // the same values again: nothing to change, a duplicate
        var same = upload(arAcct, "AGENT_MASTER", AGENTS, agentRow(code, "Agency One (synthetic)") + "\n"); // another file, the same row
        assertThat(same.duplicateRows()).isEqualTo(1);
        assertThat(same.validRows()).isZero();

        // a changed name: an update, with the values before it kept on the row
        var changed = upload(arAcct, "AGENT_MASTER", AGENTS, agentRow(code, "Agency One Renamed (synthetic)"));
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.rows(ctx, changed.id()))).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo("VALID");
            assertThat(r.change()).isEqualTo("UPDATE");
            assertThat(r.before()).containsEntry("agency_name", "Agency One (synthetic)");
            assertThat(r.values()).containsEntry("agency_name", "Agency One Renamed (synthetic)");
        });
        commit(arAcct, "IMPORT_AGENT_MASTER", changed);
        assertThat(jdbc.sql("SELECT agency_name FROM ar.agent WHERE agency_code = :c").param("c", code).query(String.class).single())
                .isEqualTo("Agency One Renamed (synthetic)");
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, changed.id())).reconciliation()).isEqualTo("MATCHED");
    }

    @Test
    void controlFiguresAreMandatoryAndTheHashTotalIsChecked() {
        agent("RA" + sfx);
        var rows = "CO" + sfx + "," + today + ",RC" + sfx + ",RA" + sfx + ",,,ONCOLL,1250.50,\n";
        var csv = REMIT + "\n" + rows;
        // a financial upload needs the row count and the control total
        var noCount = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "REMITTANCE", "nc" + sfx + ".csv", stream(csv), null,
                new BigDecimal("1250.50"), null));
        assertThat(noCount.status()).isEqualTo("FILE_REJECTED");
        var noTotal = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "REMITTANCE", "nt" + sfx + ".csv", stream(csv), 1, null, null));
        assertThat(noTotal.status()).isEqualTo("FILE_REJECTED");
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, noTotal.id())).fileErrors()).anyMatch(e -> e.contains("control total"));
        // the declared figures must agree with the file, the hash total too
        var wrongTotal = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "REMITTANCE", "wt" + sfx + ".csv", stream(csv), 1,
                new BigDecimal("1250.00"), null));
        assertThat(wrongTotal.status()).isNotEqualTo("VALIDATED");
        var probe = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "REMITTANCE", "pr" + sfx + ".csv", stream(csv), 1,
                new BigDecimal("1250.50"), null));
        var hash = Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, probe.id())).hashTotal();
        assertThat(hash).isNotNull().isPositive();
        var wrongHash = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "REMITTANCE", "wh" + sfx + ".csv", stream(csv), 1,
                new BigDecimal("1250.50"), hash.add(BigDecimal.ONE)));
        assertThat(wrongHash.status()).isNotEqualTo("VALIDATED");
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, wrongHash.id())).fileErrors()).anyMatch(e -> e.toLowerCase().contains("hash"));
        var good = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "REMITTANCE", "ok" + sfx + ".csv", stream(csv), 1,
                new BigDecimal("1250.50"), hash));
        commit(arAcct, "IMPORT_REMITTANCE", good);
        var c = Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, good.id()));
        assertThat(c.reconciliation()).isEqualTo("MATCHED");
        assertThat(c.reconciledRows()).isEqualTo(1);
        assertThat(c.reconciledTotal()).isEqualByComparingTo("1250.50");
        // a master file needs the row count, not a control total
        var agentsNoCount = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "AGENT_MASTER", "an" + sfx + ".csv",
                stream(AGENTS + "\n" + agentRow("AN" + sfx, "Agency (synthetic)") + "\n"), null, null, null));
        assertThat(agentsNoCount.status()).isEqualTo("FILE_REJECTED");
        var agentsCounted = Actors.as(arAcct, () -> ImportTestSupport.uploadDeclared(ctx, "AGENT_MASTER", "ac" + sfx + ".csv",
                stream(AGENTS + "\n" + agentRow("AN" + sfx, "Agency (synthetic)") + "\n"), 1, null, null));
        assertThat(agentsCounted.status()).isEqualTo("VALIDATED");
    }

    @Test
    void aReconciliationDifferenceIsAnExceptionResolvedWithANote() {
        agent("RB" + sfx);
        var job = commit(arAcct, "IMPORT_REMITTANCE", upload(arAcct, "REMITTANCE", REMIT,
                "CO" + sfx + "," + today + ",RD" + sfx + ",RB" + sfx + ",,,ONCOLL,300.00,\n"));
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.controls(ctx, job.id())).reconciliation()).isEqualTo("MATCHED");
        // a read-back that no longer agrees (simulated here: the commit itself always agrees) is listed until resolved
        jdbc.sql("UPDATE imp.import_job SET reconciliation = 'MISMATCH', reconciliation_note = 'Read back 0 rows (simulated)' WHERE public_id = :id")
                .param("id", job.id()).update();
        assertThat(Actors.as(controller, () -> ImportTestSupport.reconciliationExceptions(ctx))).contains(job.id());
        assertThatThrownBy(() -> Actors.as(controller, () -> ImportTestSupport.resolveReconciliation(ctx, job.id(), " ")))
                .isInstanceOf(Errors.RuleViolation.class);
        var resolved = Actors.as(controller, () -> ImportTestSupport.resolveReconciliation(ctx, job.id(), "Rows reloaded by the bank (synthetic)"));
        assertThat(resolved.reconciliation()).isEqualTo("MISMATCH");
        assertThatThrownBy(() -> Actors.as(controller, () -> ImportTestSupport.resolveReconciliation(ctx, job.id(), "again")))
                .isInstanceOf(Errors.Conflict.class);
    }

    @Test
    void everyUploadTypeReconcilesAfterCommit() {
        var types = ctx.getBeansOfType(ImportType.class).values();
        assertThat(types).extracting(ImportType::code).contains("LEAVE_BALANCES", "GATEWAY_SETTLEMENT", "BANK_STATEMENT", "AGENT_MASTER");
        for (var t : types) {
            var r = t.reconcile(java.util.UUID.randomUUID().toString());
            assertThat(r).as(t.code()).isPresent();
            assertThat(r.get().rows()).as(t.code()).isZero();
        }
    }

    @Test
    void leaveCreditsAreLoadedThroughTheUploadPipeline() {
        var ar = new ArTestSupport(ctx);
        ar.employee(arAcct, "LV1" + sfx, "Employee One " + sfx, branch, "Clerk", "PLANTILLA");
        ar.employee(arAcct, "LV2" + sfx, "Employee Two " + sfx, branch, "Clerk", "PLANTILLA");
        var asOf = today.minusDays(1);
        new PfrsTestSupport(ctx).leaveBalances(chief, controller, asOf, "HRIS report (synthetic)", List.of(
                new String[] {"LV1" + sfx, "10.5", "5", "30000.00"}, new String[] {"LV2" + sfx, "3", "1.25", "25000.00"}));
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM rpt.leave_balance b JOIN ar.employee e ON e.id = b.employee_id
                WHERE b.as_of = :d AND e.employee_no IN (:a, :b) AND b.import_job IS NOT NULL""").param("d", asOf).param("a", "LV1" + sfx)
                .param("b", "LV2" + sfx).query(Long.class).single()).isEqualTo(2);
        // a corrected balance is an update with its earlier values kept
        var csv = "as_of,employee_no,vacation_days,sick_days,monthly_salary,source\n" + asOf + ",LV1" + sfx + ",11,5,30000.00,HRIS report (synthetic)\n";
        var job = Actors.as(chief, () -> ImportTestSupport.upload(ctx, "LEAVE_BALANCES", "leave" + sfx + ".csv", stream(csv)));
        assertThat(Actors.as(chief, () -> ImportTestSupport.rows(ctx, job.id()))).singleElement().satisfies(r -> {
            assertThat(r.change()).isEqualTo("UPDATE");
            assertThat(r.before()).containsEntry("vacation_days", "10.5");
        });
        Actors.as(chief, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_LEAVE_BALANCES", job.id(), controller);
        assertThat(jdbc.sql("""
                SELECT b.vacation_days FROM rpt.leave_balance b JOIN ar.employee e ON e.id = b.employee_id WHERE b.as_of = :d AND e.employee_no = :n""")
                .param("d", asOf).param("n", "LV1" + sfx).query(BigDecimal.class).single()).isEqualByComparingTo("11");
        assertThat(Actors.as(chief, () -> ImportTestSupport.controls(ctx, job.id())).reconciliation()).isEqualTo("MATCHED");
    }

    private static ByteArrayInputStream stream(String csv) {
        return new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8));
    }
}
