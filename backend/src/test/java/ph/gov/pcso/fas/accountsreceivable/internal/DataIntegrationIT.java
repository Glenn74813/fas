package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.documents.AttachmentAccessPolicy;
import ph.gov.pcso.fas.documents.AttachmentApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.ImportType;
import ph.gov.pcso.fas.imports.UploadedRecords;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.integration.internal.IntegrationMapTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Data integration (TOR 9.1-9.3) on SQL Server: the details stated with an upload are checked against the file, kept
 * and shown; the upload history is searched, exported and leads to the original file and the records written; every
 * upload type publishes its required format with code lists, samples and a version; and the integration map shows each
 * flow between the modules and each connection with another system with its last run, errors and consistency. Agencies,
 * banks, references and amounts are synthetic test data.
 */
@Tag("TOR-9.1")
@Tag("TOR-9.2")
@Tag("TOR-9.3")
class DataIntegrationIT extends ArItBase {

    private ImportTestSupport.Job remit(String reference, YearMonth period, String fund, String office, String row, String amount) {
        var csv = REMIT + "\n" + row + "\n";
        return Actors.as(arAcct, () -> ImportTestSupport.uploadWithDetails(ctx, "REMITTANCE", "remit-" + reference + "-" + row.hashCode() + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), 1, new BigDecimal(amount), reference, period == null ? null : period.toString(),
                fund, office, "Remittances of the week (synthetic)"));
    }

    @Test
    void theDetailsOfAnUploadAreCheckedKeptAndLeadToTheRecordsWritten() {
        agent("DA" + sfx);
        var ref = "TR-" + sfx;
        var month = YearMonth.from(today);
        var row = "CO" + sfx + "," + today + ",DR" + sfx + ",DA" + sfx + ",,,ONCOLL,980.25,";
        var good = remit(ref, month, "operating", branchCode, row, "980.25");
        assertThat(good.status()).as(() -> Actors.as(arAcct, () -> ImportTestSupport.errors(ctx, good.id()))).isEqualTo("VALIDATED");
        var d = Actors.as(arAcct, () -> ImportTestSupport.details(ctx, good.id()));
        assertThat(d.reference()).isEqualTo(ref);
        assertThat(d.period()).isEqualTo(month.toString());
        assertThat(d.fundCode()).isEqualTo("OPERATING");
        assertThat(d.officeCode()).isEqualTo(branchCode);
        assertThat(d.remarks()).contains("synthetic");
        assertThat(d.formatVersion()).isNotNull().isPositive();
        assertThat(d.channel()).isEqualTo("FILE");
        assertThat(d.sha256()).hasSize(64);

        // a row dated outside the stated period is an error naming the column, so the file cannot be submitted
        var other = "CO" + sfx + "," + today + ",DS" + sfx + ",DA" + sfx + ",,,ONCOLL,10.00,";
        var outside = remit(ref + "B", month.minusMonths(1), null, null, other, "10.00");
        assertThat(outside.status()).isEqualTo("HAS_ERRORS");
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.errors(ctx, outside.id()))).contains("remittance_date").contains("outside the period");
        // a fund or office that is not in use is refused at once
        assertThatThrownBy(() -> remit(ref + "C", month, "NO_SUCH_FUND", null, other, "10.00")).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("NO_SUCH_FUND");
        assertThatThrownBy(() -> remit(ref + "D", month, null, "NO-SUCH-OFFICE", other, "10.00")).isInstanceOf(Errors.RuleViolation.class);

        // nothing is written before approval; afterwards the upload leads to the remittance it wrote
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.records(ctx, good.id()))).isEmpty();
        Actors.as(arAcct, () -> ImportTestSupport.submit(ctx, good.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_REMITTANCE", good.id(), arSup);
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.records(ctx, good.id()))).containsExactly("Remittance DR" + sfx);

        // the original file stays downloadable by those who may upload or read uploads, not by others
        var policy = ctx.getBeansOfType(AttachmentAccessPolicy.class).values().stream().filter(p -> p.ownerType().equals("IMPORT_JOB")).findFirst()
                .orElseThrow();
        assertThat(Actors.as(arAcct, () -> policy.canRead("REMITTANCE"))).isTrue();
        assertThat(Actors.as(arAcct, () -> policy.canRead("JOURNALS"))).isFalse();
        assertThat(Actors.as(controller, () -> policy.canRead("JOURNALS"))).isTrue();
    }

    @Test
    void theUploadHistoryIsSearchedByTypeUploaderDateStatusAndTextAndExported() {
        agent("DH" + sfx);
        var ref = "HX-" + sfx;
        var good = remit(ref, null, null, null, "CO" + sfx + "," + today + ",HR" + sfx + ",DH" + sfx + ",,,ONCOLL,55.00,", "55.00");
        var bad = remit(ref + "-BAD", null, null, null, "CO" + sfx + "," + today + ",HS" + sfx + ",NOAGENT" + sfx + ",,,ONCOLL,-1,", "-1");
        assertThat(bad.status()).isNotEqualTo("VALIDATED");

        // the uploader's own uploads, by type, text, date and status
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.history(ctx, "REMITTANCE", null, today, today, null, null, ref, false)))
                .contains(good.id(), bad.id());
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.history(ctx, null, null, null, null, "VALIDATED", null, ref, false)))
                .contains(good.id()).doesNotContain(bad.id());
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.history(ctx, null, null, null, null, null, "API", ref, false))).isEmpty();
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.history(ctx, "BANK_STATEMENT", null, null, null, null, null, ref, false))).isEmpty();
        assertThat(Actors.as(arAcct, () -> ImportTestSupport.history(ctx, null, null, today.plusDays(1), null, null, null, ref, false))).isEmpty();
        // everyone's uploads need the permission to read every upload; then the uploader's name filters them
        assertThatThrownBy(() -> Actors.as(arAcct, () -> ImportTestSupport.history(ctx, null, null, null, null, null, null, ref, true)))
                .isInstanceOf(Errors.Forbidden.class);
        assertThat(Actors.as(controller, () -> ImportTestSupport.history(ctx, null, "AR Accountant", null, null, null, null, ref, true)))
                .contains(good.id(), bad.id());
        assertThat(Actors.as(controller, () -> ImportTestSupport.history(ctx, null, "Nobody By This Name", null, null, null, null, ref, true)))
                .isEmpty();

        // exported to Excel and CSV with the details and the file's checksum
        var csv = Actors.as(controller, () -> ImportTestSupport.historyCsv(ctx, "REMITTANCE", true));
        assertThat(csv).contains("SHA-256").contains(ref);
        var xlsx = Actors.as(controller, () -> ImportTestSupport.historyXlsx(ctx, "REMITTANCE", true));
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var sheet = wb.getSheet("Upload history");
            assertThat(sheet).isNotNull();
            var found = false;
            for (var r : sheet) {
                for (var c : r) {
                    found |= c.toString().equals(ref);
                }
            }
            assertThat(found).as("the reference is in the export").isTrue();
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }

        // other stored files (supporting documents …) are listed for readers of every upload, the import files left out
        var tx = new TransactionTemplate(ctx.getBean(PlatformTransactionManager.class));
        var name = "evidence-" + sfx + ".csv";
        Actors.as(arAcct, () -> tx.execute(s -> {
            try {
                return ctx.getBean(AttachmentApi.class).store("AR_COLLECTION", UUID.randomUUID().toString(), name,
                        new ByteArrayInputStream("a,b\n1,2\n".getBytes(StandardCharsets.UTF_8)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }));
        assertThat(Actors.as(controller, () -> ImportTestSupport.otherFiles(ctx, sfx))).contains(name);
        assertThatThrownBy(() -> Actors.as(arAcct, () -> ImportTestSupport.otherFiles(ctx, sfx))).isInstanceOf(Errors.Forbidden.class);
    }

    @Test
    void everyUploadTypePublishesItsFormatAndListsTheRecordsItWrote() {
        var types = ctx.getBeansOfType(ImportType.class).values();
        var owners = ctx.getBeansOfType(UploadedRecords.class).values();
        for (var t : types) {
            var owner = owners.stream().filter(o -> o.typeCodes().contains(t.code())).toList();
            assertThat(owner).as(t.code() + " has one module listing what its uploads wrote").hasSize(1);
            assertThat(owner.get(0).records(t.code(), UUID.randomUUID().toString(), 5)).as(t.code()).isEmpty();
            var f = ImportTestSupport.format(ctx, t.code());
            assertThat(f.version()).as(t.code()).isPositive();
            assertThat(f.versions()).as(t.code()).isPositive();
            assertThat(f.samples()).as(t.code()).isNotEmpty();
            try (var wb = new XSSFWorkbook(new ByteArrayInputStream(ImportTestSupport.templateXlsx(ctx, t.code())))) {
                assertThat(wb.getSheetAt(0).getSheetName()).isEqualTo(t.code());
                assertThat(wb.getSheet("Instructions")).isNotNull();
                assertThat(wb.getSheet("Sample")).as(t.code()).isNotNull();
                assertThat(wb.getSheet("Code lists")).isNotNull();
                assertThat(wb.getSheet("Format").getRow(1).getCell(1).getStringCellValue()).isEqualTo(Integer.toString(f.version()));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        }
        // the fund, office and account columns of a journal upload name their code lists; the period is the posting date
        var journals = ImportTestSupport.format(ctx, "JOURNALS");
        assertThat(journals.codeLists()).containsEntry("fund_code", "Funds").containsEntry("org_unit_code", "Offices and org units")
                .containsEntry("account_code", "Accounts (active)");
        assertThat(journals.periodColumn()).isEqualTo("posting_date");
        assertThat(journals.samples().get(0).get("fund_code")).isIn("CHARITY", "OPERATING", "PRIZE");
        // the format version does not change while the columns stay the same
        assertThat(ImportTestSupport.format(ctx, "JOURNALS").version()).isEqualTo(journals.version());
    }

    @Test
    void theIntegrationMapShowsEachFlowWithItsLastRunErrorsAndConsistency() {
        agent("DM" + sfx);
        var job = remit("MP-" + sfx, null, null, null, "CO" + sfx + "," + today + ",MR" + sfx + ",DM" + sfx + ",,,ONCOLL,120.00,", "120.00");
        Actors.as(arAcct, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_REMITTANCE", job.id(), arSup);
        // a rejected file counts as an error of its flow
        remit("MP-" + sfx + "-X", null, null, null, "CO" + sfx + "," + today + ",MS" + sfx + ",NOAGENT" + sfx + ",,,ONCOLL,-5,", "-5");

        var map = Actors.as(controller, () -> IntegrationMapTestSupport.map(ctx, true));
        assertThat(map.flows()).extracting(IntegrationMapTestSupport.Flow::code).containsExactlyElementsOf(IntegrationMapTestSupport.flowCodes())
                .contains("PAYABLES_GL", "PROCUREMENT_BUDGET", "INVENTORY_GL", "PROPERTY_GL", "CASH_GL", "RECEIVABLES_GL", "BILLING_AR", "BANK_RECON_GL");
        var ar = map.flows().stream().filter(f -> f.code().equals("RECEIVABLES_GL")).findFirst().orElseThrow();
        assertThat(ar.lastRun()).isNotNull();
        assertThat(ar.runs()).isPositive();
        assertThat(ar.errors()).isPositive();
        assertThat(ar.status()).isEqualTo("ATTENTION");
        assertThat(ar.consistency()).isIn("AGREES", "DIFFERS", "NOT_CHECKED");
        assertThat(map.external()).extracting(IntegrationMapTestSupport.External::code)
                .contains("LOTTERY", "BANKS", "PAYMENT_GATEWAY", "BIR_EIS", "HRIS", "CSIS", "EMAIL_SMS", "WEBHOOKS");
        var lottery = map.external().stream().filter(e -> e.code().equals("LOTTERY")).findFirst().orElseThrow();
        assertThat(lottery.runs()).isPositive();
        assertThat(map.external().stream().filter(e -> e.code().equals("CSIS")).findFirst().orElseThrow().state()).isIn("SIMULATED", "IN_USE"); // increment 100: the demo CSIS connector

        // only those who watch integrations, uploads or the books see the map
        var nobody = new IdentityFixtures(ctx).user("No Role " + sfx);
        assertThatThrownBy(() -> Actors.as(nobody, () -> IntegrationMapTestSupport.map(ctx, false))).isInstanceOf(Errors.Forbidden.class);
    }
}
