package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Journal entry, TOR 4.1-4.9 (increment 76): numbering only at posting, every validation reason at once, copies by line
 * item with their source, reversal checks, accrual auto-reversal cleared by approval, and API batches through the import
 * pipeline. Fiscal year 2163 is this test's; data is synthetic.
 */
@Tag("TOR-4.1")
class JournalEntryIT extends SqlServerIntegrationTest {

    static final int YEAR = 2163;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JournalService journals;
    @Autowired
    JournalEntryDetails details;
    @Autowired
    AutoReversalJob autoReversal;
    @Autowired
    JdbcClient jdbc;

    long accountant, chief;
    UUID unit;
    String sfx, unitCode, cash, expense, payable;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("Accountant");
        chief = fx.user("Chief Accountant");
        var controller = fx.user("Controller");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unitCode = "JE" + sfx;
        unit = new OrgFixtures(ctx).unit(chief, unitCode, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1JE" + sfx, "ASSET", null, true, false, null);
        expense = acct.account(controller, "5JE" + sfx, "EXPENSE", null, true, false, null);
        payable = acct.account(controller, "2JE" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        synchronized (JournalEntryIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", YEAR).query(Long.class).single() == 0) {
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
    }

    private static LocalDate day(int month, int d) {
        return LocalDate.of(YEAR, month, d);
    }

    private JournalService.LineInput dr(String account, String amount) {
        return new JournalService.LineInput(account, "OPERATING", unit, "Line " + account, new BigDecimal(amount), null, null, null);
    }

    private JournalService.LineInput cr(String account, String amount) {
        return new JournalService.LineInput(account, "OPERATING", unit, "Line " + account, null, new BigDecimal(amount), null, null);
    }

    private JournalService.JournalView posted(LocalDate date, String description, JournalService.LineInput... lines) {
        var d = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, description, null, List.of(lines))));
        new AccountingFixtures(ctx).submitAndApprove(accountant, chief, d.id());
        return Actors.as(chief, () -> journals.get(d.id()));
    }

    @Test
    void aDraftHasATemporaryReferenceAndIsNumberedOnlyWhenPosted() {
        var draft = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(day(1, 5), day(1, 5), false, "Numbering",
                null, List.of(dr(expense, "10.00"), cr(cash, "10.00")))));
        assertThat(draft.journalNo()).isNull();
        var info = Actors.as(accountant, () -> details.details(draft.id()));
        assertThat(info.reference()).isEqualTo(JournalEntryDetails.draftRef(draft.id())).startsWith("REF-");
        assertThat(info.numbered()).isFalse();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM cfg.number_allocation WHERE document_ref = :r").param("r", draft.id().toString())
                .query(Long.class).single()).isZero();

        new AccountingFixtures(ctx).submitAndApprove(accountant, chief, draft.id());
        var after = Actors.as(chief, () -> details.details(draft.id()));
        assertThat(after.numbered()).isTrue();
        assertThat(after.reference()).startsWith("JEV-");
        // the series may be kept per fund or journal type: both are offered to it
        var j = ctx.getBean(JournalRepository.class).findByPublicId(draft.id()).orElseThrow();
        assertThat(PostingService.numberScope(j)).containsEntry("FUND", "OPERATING").containsEntry("TYPE", "MANUAL");
    }

    @Test
    void theCheckReturnsEveryReasonAtOnceWithTheLineConcerned() {
        var in = new JournalService.JournalInput(day(1, 6), day(1, 6), false, "Check", null, List.of(
                new JournalService.LineInput("NO-SUCH-" + sfx, "OPERATING", unit, null, new BigDecimal("5.00"), null, null, null),
                new JournalService.LineInput(cash, "NOFUND", unit, null, null, new BigDecimal("3.00"), null, null),
                new JournalService.LineInput(payable, "OPERATING", unit, null, null, new BigDecimal("1.00"), "EMPLOYEE", "S-1")));
        var problems = Actors.as(accountant, () -> journals.check(in));
        assertThat(problems).extracting(DomainException.Violation::field, DomainException.Violation::code).contains(
                org.assertj.core.groups.Tuple.tuple("lines[0].accountCode", "UNKNOWN_ACCOUNT"),
                org.assertj.core.groups.Tuple.tuple("lines[1].fundCode", "UNKNOWN_FUND"),
                org.assertj.core.groups.Tuple.tuple("lines[2].subledgerType", "SUBLEDGER_TYPE_MISMATCH"));
        assertThat(problems).extracting(DomainException.Violation::code).contains("UNBALANCED");

        var noPeriod = new JournalService.JournalInput(LocalDate.of(YEAR + 1, 1, 6), LocalDate.of(YEAR + 1, 1, 6), false, "Check",
                null, List.of(dr(expense, "5.00"), cr(cash, "4.00")));
        assertThat(Actors.as(accountant, () -> journals.check(noPeriod))).extracting(DomainException.Violation::code)
                .contains("UNBALANCED", "NO_PERIOD");

        var good = new JournalService.JournalInput(day(1, 6), day(1, 6), false, "Check", null, List.of(dr(expense, "5.00"), cr(cash, "5.00")));
        assertThat(Actors.as(accountant, () -> journals.check(good))).isEmpty();
        // a blank subsidiary ledger on a control account is taken from the chart
        var saved = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(day(1, 6), day(1, 6), false, "Payable", null, List.of(
                dr(expense, "5.00"), new JournalService.LineInput(payable, "OPERATING", unit, null, null, new BigDecimal("5.00"), null, "S-1")))));
        assertThat(saved.lines().get(1).subledgerType()).isEqualTo("SUPPLIER");
    }

    @Test
    void lineItemsOfEarlierJournalsAreCopiedIntoADraftWithTheirSource() {
        var a = posted(day(2, 3), "Source A", dr(expense, "100.00"), cr(cash, "100.00"));
        var b = posted(day(2, 4), "Source B", dr(expense, "7.50"), cr(cash, "7.50"));
        var copy = Actors.as(accountant, () -> journals.copyLines(new JournalService.CopyLinesInput(null, List.of(
                new JournalService.LineRef(a.id(), 1), new JournalService.LineRef(b.id(), 2)), day(2, 10), null)));
        assertThat(copy.status()).isEqualTo("DRAFT");
        assertThat(copy.postingDate()).isEqualTo(day(2, 10));
        assertThat(copy.description()).contains(a.journalNo()).contains(b.journalNo());
        assertThat(copy.lines()).extracting(JournalService.LineView::debit).usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("100.00"), BigDecimal.ZERO);
        // more lines into the same draft, then it balances
        var more = Actors.as(accountant, () -> journals.copyLines(new JournalService.CopyLinesInput(copy.id(), List.of(
                new JournalService.LineRef(a.id(), 2), new JournalService.LineRef(b.id(), 1)), null, null)));
        assertThat(more.lines()).hasSize(4);
        assertThat(more.totalDebit()).isEqualByComparingTo(more.totalCredit());
        var info = Actors.as(accountant, () -> details.details(copy.id()));
        assertThat(info.copiedFrom()).extracting(JournalEntryDetails.CopiedFrom::lineNo, JournalEntryDetails.CopiedFrom::journalNo,
                JournalEntryDetails.CopiedFrom::sourceLineNo).containsExactly(
                org.assertj.core.groups.Tuple.tuple(1, a.journalNo(), 1), org.assertj.core.groups.Tuple.tuple(2, b.journalNo(), 2),
                org.assertj.core.groups.Tuple.tuple(3, a.journalNo(), 2), org.assertj.core.groups.Tuple.tuple(4, b.journalNo(), 1));
        assertThat(Actors.as(chief, () -> details.details(a.id())).copiedInto()).extracting(JournalEntryDetails.CopiedInto::journalId)
                .containsOnly(copy.id());
        // the whole entry too, with its link
        var whole = Actors.as(accountant, () -> journals.copy(a.id()));
        assertThat(Actors.as(accountant, () -> details.details(whole.id())).copiedFrom()).singleElement()
                .satisfies(c -> assertThat(c.lineNo()).isNull());
        // another preparer's draft is not mine to add to; a line that does not exist is refused
        assertThatThrownBy(() -> Actors.as(chief, () -> journals.copyLines(new JournalService.CopyLinesInput(copy.id(), List.of(
                new JournalService.LineRef(a.id(), 1)), null, null)))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.copyLines(new JournalService.CopyLinesInput(null, List.of(
                new JournalService.LineRef(a.id(), 9)), null, null)))).isInstanceOf(Errors.NotFound.class);
    }

    @Test
    void aReversalIsRefusedWhenNoOpenPeriodCoversItsDate() {
        var p = posted(day(3, 3), "To reverse", dr(expense, "12.00"), cr(cash, "12.00"));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.requestReversal(p.id(), LocalDate.of(YEAR + 1, 2, 1), "Wrong year")))
                .isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(DomainException.Violation::code).contains("NO_PERIOD"));
        var rev = Actors.as(accountant, () -> journals.requestReversal(p.id(), day(3, 4), "Wrong account"));
        assertThat(rev.status()).isEqualTo("PENDING_APPROVAL");
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(JournalService.REVERSAL_WORKFLOW, rev.id(), accountant))
                .isInstanceOf(DomainException.class);
        new WorkflowFixtures(ctx).approve(JournalService.REVERSAL_WORKFLOW, rev.id(), chief);
        var after = Actors.as(chief, () -> journals.get(p.id()));
        assertThat(after.status()).isEqualTo("REVERSED");
        assertThat(after.reversedBy()).isEqualTo(rev.id());
        assertThat(Actors.as(chief, () -> journals.get(rev.id())).reversalOf()).isEqualTo(p.id());
    }

    @Test
    void accrualsAreReversedOnTheirDateAsTheirPreparerChose() {
        // sent for approval on the date: prepared in the preparer's name, approved by someone else
        var forApproval = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(day(4, 30), day(4, 30), false,
                "Accrued utilities (approval)", day(5, 1), List.of(dr(expense, "300.00"), cr(cash, "300.00")), "FOR_APPROVAL")));
        new AccountingFixtures(ctx).submitAndApprove(accountant, chief, forApproval.id());
        // posted on the date under the accrual's approval
        var auto = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(day(4, 30), day(4, 30), false,
                "Accrued rent (auto)", day(5, 1), List.of(dr(expense, "200.00"), cr(cash, "200.00")))));
        new AccountingFixtures(ctx).submitAndApprove(accountant, chief, auto.id());
        assertThat(Actors.as(chief, () -> details.details(forApproval.id())).autoReverseMode()).isEqualTo("FOR_APPROVAL");
        assertThat(Actors.as(chief, () -> details.details(auto.id())).autoReverseMode()).isEqualTo("AUTO_POST");

        var pending = Actors.as(chief, () -> details.pendingAutoReversals(day(5, 31), day(4, 30)));
        assertThat(pending).filteredOn(p -> p.id().equals(forApproval.id()) || p.id().equals(auto.id()))
                .extracting(JournalEntryDetails.PendingAutoReversal::state).containsOnly("SCHEDULED");

        autoReversal.run(day(5, 1));
        var autoAfter = Actors.as(chief, () -> journals.get(auto.id()));
        assertThat(autoAfter.status()).isEqualTo("REVERSED");
        var autoRev = Actors.as(chief, () -> journals.get(autoAfter.reversedBy()));
        assertThat(autoRev.approvedBy()).isEqualTo(autoAfter.approvedBy());
        assertThat(autoRev.postingDate()).isEqualTo(day(5, 1));

        assertThat(Actors.as(chief, () -> journals.get(forApproval.id())).status()).isEqualTo("POSTED");
        var waiting = Actors.as(chief, () -> details.pendingAutoReversals(null, day(5, 1))).stream()
                .filter(p -> p.id().equals(forApproval.id())).findFirst().orElseThrow();
        assertThat(waiting.state()).isEqualTo("AWAITING_APPROVAL");
        assertThat(Actors.as(chief, () -> journals.get(waiting.reversalId())).preparedBy()).isEqualTo(forApproval.preparedBy());
        autoReversal.run(day(5, 2)); // nothing twice while it waits
        assertThat(Actors.as(chief, () -> details.details(forApproval.id())).autoReversalRuns()).singleElement()
                .satisfies(r -> assertThat(r.outcome()).isEqualTo("SUBMITTED"));
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(JournalService.REVERSAL_WORKFLOW, waiting.reversalId(), accountant))
                .isInstanceOf(DomainException.class);
        new WorkflowFixtures(ctx).approve(JournalService.REVERSAL_WORKFLOW, waiting.reversalId(), chief);
        assertThat(Actors.as(chief, () -> journals.get(forApproval.id())).status()).isEqualTo("REVERSED");
        assertThat(Actors.as(chief, () -> details.pendingAutoReversals(null, day(5, 2)))).extracting(JournalEntryDetails.PendingAutoReversal::id)
                .doesNotContain(forApproval.id(), auto.id());
    }

    private Map<String, String> row(String ref, int lineNo, String account, String debit, String credit) {
        return Map.of("journal_ref", ref, "posting_date", day(6, 3).toString(), "description", "API batch " + ref, "line_no", Integer.toString(lineNo),
                "account_code", account, "fund_code", "OPERATING", "org_unit_code", unitCode, "debit", debit, "credit", credit);
    }

    @Test
    void apiBatchesGoThroughTheImportPipelineOnceUnderTheirKey() {
        var ref = "API-" + sfx;
        var rows = List.of(row(ref, 1, expense, "250.00", ""), row(ref, 2, cash, "", "250.00"));
        var key = "batch-" + sfx + "-0001";
        var first = Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, key, "JOURNALS", ref, rows, 2, new BigDecimal("250.00"), true));
        assertThat(first.replayed()).isFalse();
        assertThat(first.job().status()).isEqualTo("PENDING_APPROVAL");
        assertThat(ImportTestSupport.channel(ctx, first.job().id())).containsExactly("API", key);

        var again = Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, key, "JOURNALS", ref, rows, 2, new BigDecimal("250.00"), true));
        assertThat(again.replayed()).isTrue();
        assertThat(again.job().id()).isEqualTo(first.job().id());
        assertThatThrownBy(() -> Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, key, "JOURNALS", ref,
                List.of(row(ref, 1, expense, "1.00", ""), row(ref, 2, cash, "", "1.00")), 2, new BigDecimal("1.00"), false)))
                .isInstanceOf(Errors.Conflict.class);

        new WorkflowFixtures(ctx).approve("IMPORT_JOURNALS", first.job().id(), chief);
        var imported = Actors.as(chief, () -> journals.search(new JournalService.SearchFilter("POSTED", "IMPORTED", null, day(6, 1), day(6, 30), ref, null)));
        assertThat(imported).hasSize(1);

        // the same validation as a file: every bad row with its reasons, and the journal must balance
        var badRef = "APIB-" + sfx;
        var bad = Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, "batch-" + sfx + "-0002", "JOURNALS", badRef,
                List.of(row(badRef, 1, "NO-SUCH-" + sfx, "5.00", ""), row(badRef, 2, payable, "", "4.00")), 2, new BigDecimal("5.00"), true));
        assertThat(bad.job().status()).isEqualTo("HAS_ERRORS");
        assertThat(bad.rows()).hasSize(2);
        assertThat(bad.rows().get(0)).satisfies(r -> assertThat(String.join(" ", r.errors())).contains("does not exist"));
        assertThat(bad.rows().get(1)).satisfies(r -> assertThat(String.join(" ", r.errors())).contains("subledger_ref"));
        // fields the template does not have are named; a key is required
        assertThatThrownBy(() -> Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, "batch-" + sfx + "-0003", "JOURNALS", "x",
                List.of(Map.of("journal_ref", "x", "amount", "1")), 1, BigDecimal.ONE, false))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("template");
        assertThatThrownBy(() -> Actors.as(accountant, () -> ImportTestSupport.ingest(ctx, " ", "JOURNALS", ref, rows, 2, new BigDecimal("250.00"), false)))
                .isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void aJournalNotYetPostedPrintsAsAWatermarkedDraft() {
        var draft = Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(day(7, 1), day(7, 1), false, "Print me",
                null, List.of(dr(expense, "9.00"), cr(cash, "9.00")))));
        var data = Actors.as(accountant, () -> ctx.getBean(JournalDocuments.class).data(JournalDocuments.JEV, draft.id().toString(), Map.of()));
        assertThat(data.get("jevNo").toString()).startsWith(JournalEntryDetails.draftRef(draft.id()));
        assertThat(data.get(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL)).isEqualTo("DRAFT — NOT APPROVED");
        new AccountingFixtures(ctx).submitAndApprove(accountant, chief, draft.id());
        var posted = Actors.as(chief, () -> ctx.getBean(JournalDocuments.class).data(JournalDocuments.JEV, draft.id().toString(), Map.of()));
        assertThat(posted).doesNotContainKey(ph.gov.pcso.fas.documents.DocumentDataSource.NOT_FINAL);
        assertThat(posted.get("jevNo").toString()).startsWith("JEV-");
    }
}
