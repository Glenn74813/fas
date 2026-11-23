package ph.gov.pcso.fas.documents.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Document templates (TOR 1.22) on SQL Server: versions are approved by someone else and supersede the one in use; unsafe
 * templates are refused; a journal prints as a Journal Entry Voucher through the sample COA-format template, and the
 * second print is marked as a reprint.
 */
@Tag("TOR-1.22")
class DocumentTemplatesIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    DocumentTemplateService templates;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    @Test
    void versionsAreApprovedAndAJournalPrintsAsAJevWithReprintsMarked() throws Exception {
        var fx = new IdentityFixtures(ctx);
        var maker = fx.user("Config Maker");
        fx.activeGrant(maker, "CONFIG_MAKER");
        var approver = fx.user("Config Approver");
        fx.activeGrant(approver, "CONFIG_APPROVER");
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var clerk = fx.user("AP Clerk");
        fx.activeGrant(clerk, "AP_CLERK");
        var today = LocalDate.now(ZoneId.of("Asia/Manila"));
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (DocumentTemplatesIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
        }
        var types = Actors.as(maker, () -> templates.types());
        assertThat(types).extracting(DocumentTemplateService.TypeView::code).contains("JOURNAL_ENTRY_VOUCHER", "DISBURSEMENT_VOUCHER",
                "INSPECTION_ACCEPTANCE_REPORT", "SUPPLIER_CONFIRMATION", "TRANSMITTAL_SLIP");
        assertThatThrownBy(() -> Actors.as(clerk, () -> templates.types())).isInstanceOf(Errors.Forbidden.class);

        // unsafe or unexplained templates are refused; the proposer cannot approve
        assertThatThrownBy(() -> Actors.as(maker, () -> templates.propose(new DocumentTemplateService.ProposeInput("TRANSMITTAL_SLIP", "x",
                "<p onclick=\"steal()\">x</p>", "test")))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(maker, () -> templates.propose(new DocumentTemplateService.ProposeInput("TRANSMITTAL_SLIP", "x", "<p>x</p>", " "))))
                .isInstanceOf(Errors.RuleViolation.class);
        var jevBody = Files.readString(DocumentFixtures.SAMPLES.resolve("JOURNAL_ENTRY_VOUCHER.html"));
        // the sample prints COA's own JEV workbook ({{form}}), so it is proposed with it
        assertThatThrownBy(() -> Actors.as(maker, () -> templates.propose(new DocumentTemplateService.ProposeInput("JOURNAL_ENTRY_VOUCHER", "JEV v0", jevBody,
                "Without its workbook")))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("attach the workbook");
        var jevLayout = java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(DocumentFixtures.SAMPLES.resolveSibling("coa-excel")
                .resolve("JOURNAL_ENTRY_VOUCHER.xlsx")));
        var v1 = Actors.as(maker, () -> templates.propose(new DocumentTemplateService.ProposeInput("JOURNAL_ENTRY_VOUCHER", "JEV v1", jevBody, "Sample COA format",
                jevLayout, "JEV.xlsx")));
        assertThatThrownBy(() -> Actors.as(maker, () -> templates.propose(new DocumentTemplateService.ProposeInput("JOURNAL_ENTRY_VOUCHER", "JEV v1b", jevBody, "again",
                jevLayout, "JEV.xlsx")))).isInstanceOf(Errors.Conflict.class);
        var wf = new WorkflowFixtures(ctx);
        assertThatThrownBy(() -> wf.approve(DocumentTemplateService.WORKFLOW, v1.id(), maker)).isInstanceOf(DomainException.class);
        wf.approve(DocumentTemplateService.WORKFLOW, v1.id(), approver);

        // the preview fills a draft with synthetic data only
        var preview = Actors.as(maker, () -> templates.preview("JOURNAL_ENTRY_VOUCHER", jevBody));
        assertThat(preview).contains("JEV-2026-000123").contains("SAMPLE — NOT A VALID DOCUMENT");

        // a posted journal prints through the approved template: the original, then a reprint
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var unit = new OrgFixtures(ctx).unit(chief, "DT" + sfx, AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1DT" + sfx, "ASSET", null, true, false, null);
        var equity = acct.account(controller, "3DT" + sfx, "EQUITY", null, true, false, null);
        var ref = "DOC-" + sfx;
        var posted = Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "TEST", ref, "POSTED", ref, today, today, false,
                "Opening balance & <test>", List.of(new PostingApi.Line(cash, "OPERATING", unit, new BigDecimal("1234.50"), null, "cash", null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, new BigDecimal("1234.50"), null, null, null))))));
        var first = Actors.as(chief, () -> templates.print("JOURNAL_ENTRY_VOUCHER", posted.journalId().toString(), Map.of()));
        assertThat(first.copyNo()).isEqualTo(1);
        assertThat(first.reprint()).isFalse();
        assertThat(first.html()).contains("JOURNAL ENTRY VOUCHER").contains(posted.journalNo()).contains("1,234.50").contains("ORIGINAL")
                .contains("Opening balance &amp; &lt;test&gt;").contains("DT" + sfx);
        var second = Actors.as(chief, () -> templates.print("JOURNAL_ENTRY_VOUCHER", posted.journalId().toString(), Map.of()));
        assertThat(second.reprint()).isTrue();
        assertThat(second.html()).contains("REPRINT — COPY 2");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM doc.print_log WHERE document_ref = :r").param("r", posted.journalId().toString()).query(Long.class).single())
                .isEqualTo(2);
        // the data source applies its own access: an AP clerk cannot print journals
        assertThatThrownBy(() -> Actors.as(clerk, () -> templates.print("JOURNAL_ENTRY_VOUCHER", posted.journalId().toString(), Map.of())))
                .isInstanceOf(Errors.Forbidden.class);

        // a new version supersedes the one in use; printing uses it from then on
        var v2 = Actors.as(maker, () -> templates.propose(new DocumentTemplateService.ProposeInput("JOURNAL_ENTRY_VOUCHER", "JEV v2",
                "<p>Format per PCSO memo (v2)</p>" + jevBody, "Title per PCSO memo (synthetic)")));
        wf.approve(DocumentTemplateService.WORKFLOW, v2.id(), approver);
        assertThat(Actors.as(maker, () -> templates.versions("JOURNAL_ENTRY_VOUCHER"))).extracting(DocumentTemplateService.VersionView::status)
                .containsExactly("APPROVED", "SUPERSEDED");
        var third = Actors.as(chief, () -> templates.print("JOURNAL_ENTRY_VOUCHER", posted.journalId().toString(), Map.of()));
        assertThat(third.templateVersion()).isEqualTo(2);
        assertThat(third.html()).contains("(v2)").contains("COPY 3");
        assertThat(UUID.fromString(first.ref())).isEqualTo(posted.journalId());
    }

    @Autowired
    DocumentTimelineService timelines;

    @Test
    @Tag("MP-5.2-01")
    void aJournalsHistoryShowsEachStageWithWhoAndWhen() {
        var fx = new IdentityFixtures(ctx);
        var accountant = fx.user("Accountant");
        fx.activeGrant(accountant, "ACCOUNTANT");
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var clerk = fx.user("AP Clerk");
        fx.activeGrant(clerk, "AP_CLERK");
        var today = LocalDate.now(ZoneId.of("Asia/Manila"));
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (DocumentTemplatesIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var unit = new OrgFixtures(ctx).unit(chief, "TL" + sfx, AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1TL" + sfx, "ASSET", null, true, false, null);
        var equity = acct.account(controller, "3TL" + sfx, "EQUITY", null, true, false, null);
        var id = acct.approvedJournal(accountant, chief, today, unit, cash, equity, "500.00");
        var t = Actors.as(accountant, () -> timelines.timeline(List.of("ACCT_JOURNAL"), List.of(id.toString())));
        assertThat(t.events()).extracting(DocumentTimelineService.Event::stage)
                .contains("DRAFT", "SUBMITTED", "PENDING_APPROVAL", "APPROVED");
        assertThat(t.events()).filteredOn(e -> e.what().startsWith("Step 1")).singleElement().satisfies(e -> {
            assertThat(e.who()).isEqualTo("Chief Accountant");
            assertThat(e.stage()).isEqualTo("APPROVED");
        });
        assertThat(t.events()).filteredOn(e -> e.what().equals("Journal drafted")).singleElement().satisfies(e -> assertThat(e.who()).isEqualTo("Accountant"));
        assertThat(t.currentStage()).isIn("APPROVED", "POSTED");
        // the events are in time order
        assertThat(t.events()).isSortedAccordingTo(java.util.Comparator.comparing(DocumentTimelineService.Event::at));
        // only readers of journals (or auditors) see it; unknown workflow types need the audit right
        assertThatThrownBy(() -> Actors.as(clerk, () -> timelines.timeline(List.of("ACCT_JOURNAL"), List.of(id.toString())))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> timelines.timeline(List.of("SOMETHING_ELSE"), List.of(id.toString())))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> timelines.timeline(List.of(), List.of(id.toString())))).isInstanceOf(Errors.RuleViolation.class);
    }
}
