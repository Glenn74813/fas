package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * TOR 3.1-3.7 on SQL Server: administrator-defined segments with approved value lists and account-segment rules,
 * enforced at entry, upload and module posting and reported on; deletion only with authority and approval, refused for
 * used accounts and at the database; account versions that cannot be rewritten; scheduled changes, comparison of the
 * chart between dates, the change log, refusal of back-dated changes over closed periods, the before/after of a chart
 * revision upload, and an Excel export that keeps leading zeros and full titles. Fiscal year 2163 (and 2004, hard
 * closed) belong to this test. Segments, values and accounts are synthetic.
 */
@Tag("TOR-3.1")
@Tag("TOR-3.2")
@Tag("TOR-3.3")
@Tag("TOR-3.4")
@Tag("TOR-3.5")
@Tag("TOR-3.6")
@Tag("TOR-3.7")
class ChartControlIT extends SqlServerIntegrationTest {

    private static final int YEAR = 2163;
    private static final LocalDate EPOCH = AccountingFixtures.EPOCH;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ChartService chart;
    @Autowired
    CoaSegmentService segments;
    @Autowired
    JournalService journals;
    @Autowired
    PeriodService periods;
    @Autowired
    PostingApi postingApi;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    CoaControlController controller;

    long accountant, chief, controllerUser;
    UUID unit;
    String unitCode;
    String sfx;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        accountant = fx.user("CC Accountant");
        chief = fx.user("CC Chief Accountant");
        controllerUser = fx.user("CC Controller");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controllerUser, "CONTROLLER");
        new AccountingFixtures(ctx).ensureConfig();
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unitCode = "CC" + sfx;
        unit = new OrgFixtures(ctx).unit(chief, unitCode, EPOCH);
        synchronized (ChartControlIT.class) {
            if (Actors.as(chief, () -> periods.list()).stream().noneMatch(y -> y.yearNo() == YEAR)) {
                var acct = new AccountingFixtures(ctx);
                acct.year(chief, YEAR);
                acct.openYear(chief, YEAR);
            }
        }
    }

    private String account(String code, String type, String parent, boolean postable) {
        Actors.as(controllerUser, () -> tx.execute(s -> chart.createUnchecked(new ChartService.AccountSpec(code, type, code + " test account",
                parent, false, postable, false, null, true, EPOCH, "test fixture"), "COA_ACCOUNT_CREATED")));
        return code;
    }

    private void approveSegmentChange(CoaSegmentService.ChangeView c) {
        new WorkflowFixtures(ctx).approve(CoaSegmentService.WORKFLOW, c.id(), controllerUser);
    }

    private JournalService.LineInput line(String acct, String debit, String credit, Map<String, String> segs) {
        return new JournalService.LineInput(acct, "OPERATING", unit, null, debit == null ? null : new BigDecimal(debit),
                credit == null ? null : new BigDecimal(credit), null, null, null, null, null, segs);
    }

    private JournalService.JournalView draft(LocalDate date, JournalService.LineInput... lines) {
        return Actors.as(accountant, () -> journals.create(new JournalService.JournalInput(date, date, false, "Segment test " + sfx, null, List.of(lines))));
    }

    private static List<String> codes(Throwable t) {
        return ((DomainException) t).violations().stream().map(DomainException.Violation::code).toList();
    }

    @Test
    void segmentsAndValueListsAreApprovedAndEnforcedAtEntryUploadAndPosting() {
        var seg = "P" + sfx;
        // TOR 3.1: the administrator defines the segment; it exists only after another person approves it
        var proposal = Actors.as(chief, () -> segments.proposeSegment(new CoaSegmentService.SegmentInput(seg, "Program/activity/project " + sfx,
                "Synthetic program segment", 50, 2, 6, false, EPOCH, null, "test")));
        assertThat(Actors.as(chief, () -> segments.segments())).noneMatch(s -> s.code().equals(seg));
        assertThatThrownBy(() -> Actors.as(accountant, () -> segments.proposeSegment(new CoaSegmentService.SegmentInput("X" + sfx, "x", null, null,
                null, null, false, null, null, "no permission")))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> segments.proposeSegment(new CoaSegmentService.SegmentInput("FUND", "Fund", null, null,
                null, null, false, null, null, "reserved")))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(CoaSegmentService.WORKFLOW, proposal.id(), chief)).isInstanceOf(RuntimeException.class);
        approveSegmentChange(proposal);
        var defined = Actors.as(chief, () -> segments.segments()).stream().filter(s -> s.code().equals(seg)).findFirst().orElseThrow();
        assertThat(defined.approvedBy()).isEqualTo("CC Controller");
        assertThat(defined.maxLength()).isEqualTo(6);

        // TOR 3.6: the list of values, each approved; codes must fit the segment's lengths
        for (var v : List.of("AA1", "BB2", "CC3")) {
            approveSegmentChange(Actors.as(chief, () -> segments.proposeValue(new CoaSegmentService.ValueInput(seg, v, "Value " + v, null, null,
                    EPOCH, null, "test"))));
        }
        assertThatThrownBy(() -> Actors.as(chief, () -> segments.proposeValue(new CoaSegmentService.ValueInput(seg, "TOOLONG7", "x", null, null,
                null, null, "test")))).satisfies(t -> assertThat(codes(t)).contains("INVALID_LENGTH"));
        assertThat(Actors.as(accountant, () -> segments.values(seg, LocalDate.of(YEAR, 1, 1)))).extracting(CoaSegmentService.ValueView::code)
                .containsExactly("AA1", "BB2", "CC3");

        // rules: a summary account restricts its sub-accounts to two values; cash forbids the segment; another account requires it
        var summary = account("7S" + sfx, "EXPENSE", null, false);
        var child = account("7A" + sfx, "EXPENSE", summary, true);
        var required = account("7B" + sfx, "EXPENSE", null, true);
        var cash = account("1C" + sfx, "ASSET", null, true);
        approveSegmentChange(Actors.as(chief, () -> segments.proposeRule(new CoaSegmentService.RuleInput(summary, seg, "RESTRICTED", "ENTERED",
                List.of("AA1", "BB2"), EPOCH, "only two programs charge these"))));
        approveSegmentChange(Actors.as(chief, () -> segments.proposeRule(new CoaSegmentService.RuleInput(cash, seg, "FORBIDDEN", "ALL", null, EPOCH,
                "cash is not charged to programs"))));
        approveSegmentChange(Actors.as(chief, () -> segments.proposeRule(new CoaSegmentService.RuleInput(required, seg, "REQUIRED", "ALL", null, EPOCH,
                "every charge names its program"))));
        assertThat(Actors.as(chief, () -> segments.rules())).filteredOn(r -> r.segmentCode().equals(seg)).hasSize(3);

        var d = LocalDate.of(YEAR, 3, 10);
        Map<String, String> aa1 = Map.of(seg, "AA1");
        // at entry: a value outside the account's restriction, a value not on the list, and a forbidden segment are refused
        var notAllowed = draft(d, line(child, "100.00", null, Map.of(seg, "CC3")), line(cash, null, "100.00", null));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.submit(notAllowed.id())))
                .satisfies(t -> assertThat(codes(t)).contains("SEGMENT_VALUE_NOT_ALLOWED"));
        // a value on no list cannot even be kept on a draft
        assertThatThrownBy(() -> draft(d, line(child, "100.00", null, Map.of(seg, "ZZ9")), line(cash, null, "100.00", null)))
                .satisfies(t -> assertThat(codes(t)).contains("SEGMENT_VALUE_NOT_LISTED"));
        var forbidden = draft(d, line(child, "100.00", null, aa1), line(cash, null, "100.00", aa1));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.submit(forbidden.id())))
                .satisfies(t -> assertThat(codes(t)).contains("SEGMENT_FORBIDDEN"));
        // a valid journal posts with its segment values
        var good = draft(d, line(child, "100.00", null, aa1), line(cash, null, "100.00", null));
        Actors.as(accountant, () -> journals.submit(good.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, good.id(), chief);
        var posted = Actors.as(chief, () -> journals.get(good.id()));
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(posted.lines().get(0).segments()).containsEntry(seg, "AA1");
        // the database keeps posted segment values as they are
        assertThatThrownBy(() -> jdbc.sql("""
                UPDATE s SET value_code = 'BB2' FROM acct.journal_line_segment s JOIN acct.journal_line l ON l.id = s.journal_line_id
                JOIN acct.journal j ON j.id = l.journal_id WHERE j.public_id = :id""").param("id", good.id()).update())
                .isInstanceOf(RuntimeException.class);

        // module postings: a rule for all journals binds them too
        assertThatThrownBy(() -> Actors.as(chief, () -> tx.execute(s -> postingApi.post(new PostingApi.PostingRequest("test", "SEG_TEST", "M1-" + sfx,
                "POSTED", "seg:m1:" + sfx, d, d, false, "Module posting", List.of(new PostingApi.Line(required, "OPERATING", unit, new BigDecimal("40"),
                        null, "x", null, null), new PostingApi.Line(cash, "OPERATING", unit, null, new BigDecimal("40"), "x", null, null)))))))
                .satisfies(t -> assertThat(codes(t)).contains("SEGMENT_REQUIRED"));
        var module = Actors.as(chief, () -> tx.execute(s -> postingApi.post(new PostingApi.PostingRequest("test", "SEG_TEST", "M2-" + sfx, "POSTED",
                "seg:m2:" + sfx, d, d, false, "Module posting", List.of(new PostingApi.Line(required, "OPERATING", unit, new BigDecimal("40"), null, "x",
                        null, null).withSegments(Map.of(seg, "BB2")), new PostingApi.Line(cash, "OPERATING", unit, null, new BigDecimal("40"), "x", null,
                        null))))));
        // a reversal carries the same segment values
        var reversal = Actors.as(chief, () -> tx.execute(s -> postingApi.reverse(module.journalId(), d, "test reversal", "test")));
        assertThat(Actors.as(chief, () -> journals.get(reversal.journalId())).lines()).anySatisfy(l -> assertThat(l.segments()).containsEntry(seg, "BB2"));

        // upload: the segments column is checked row by row and posted with the journal
        var header = "journal_ref,posting_date,description,line_no,account_code,fund_code,org_unit_code,debit,credit,segments\n";
        var file = header + "SU-" + sfx + "," + d + ",Upload with segments,1," + child + ",OPERATING," + unitCode + ",25.00,," + seg + "=BB2\n"
                + "SU-" + sfx + "," + d + ",Upload with segments,2," + cash + ",OPERATING," + unitCode + ",,25.00,\n";
        var job = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "seg.csv", new ByteArrayInputStream(file.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).isEqualTo("VALIDATED");
        Actors.as(accountant, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_JOURNALS", job.id(), chief);
        var bad = header + "SB-" + sfx + "," + d + ",Bad segments,1," + child + ",OPERATING," + unitCode + ",25.00,," + seg + "=CC3\n"
                + "SB-" + sfx + "," + d + ",Bad segments,2," + cash + ",OPERATING," + unitCode + ",,25.00,\n";
        var badJob = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "bad-seg.csv", new ByteArrayInputStream(bad.getBytes(StandardCharsets.UTF_8))));
        assertThat(badJob.status()).isEqualTo("HAS_ERRORS");

        // the ledger by segment value: AA1 100 (manual); BB2 40 - 40 (module and its reversal) and 25 (upload)
        var report = Actors.as(chief, () -> segments.report(seg, LocalDate.of(YEAR, 1, 1), LocalDate.of(YEAR, 12, 31), null, null));
        assertThat(report.rows()).anySatisfy(r -> {
            assertThat(r.valueCode()).isEqualTo("AA1");
            assertThat(r.accountCode()).isEqualTo(child);
            assertThat(r.net()).isEqualByComparingTo("100.00");
        });
        assertThat(report.rows()).filteredOn(r -> r.valueCode().equals("BB2") && r.accountCode().equals(child)).singleElement()
                .satisfies(r -> assertThat(r.debit()).isEqualByComparingTo("25.00"));
        assertThat(report.rows()).filteredOn(r -> r.valueCode().equals("BB2") && r.accountCode().equals(required)).singleElement()
                .satisfies(r -> assertThat(r.net()).isEqualByComparingTo("0"));

        // a value in use cannot end before its last use; a value not yet used can
        assertThatThrownBy(() -> Actors.as(chief, () -> segments.proposeValue(new CoaSegmentService.ValueInput(seg, "AA1", null, null, null, null,
                LocalDate.of(YEAR, 1, 31), "end")))).satisfies(t -> assertThat(codes(t)).contains("USED_AFTER_END"));
        approveSegmentChange(Actors.as(chief, () -> segments.proposeValue(new CoaSegmentService.ValueInput(seg, "CC3", null, null, null, null,
                LocalDate.of(YEAR, 1, 31), "no longer used"))));
        assertThat(Actors.as(chief, () -> segments.values(seg, LocalDate.of(YEAR, 6, 1)))).extracting(CoaSegmentService.ValueView::code)
                .containsExactly("AA1", "BB2");
        // every request and decision is kept, with before and after
        assertThat(Actors.as(chief, () -> segments.changes(true))).filteredOn(c -> c.subject().startsWith(seg) || c.subject().endsWith("/" + seg))
                .hasSizeGreaterThanOrEqualTo(8).allSatisfy(c -> assertThat(c.status()).isEqualTo("APPLIED"));
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM acct.coa_segment_value WHERE segment_code = :s").param("s", seg).update())
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void aRequiredSegmentBindsEnteredJournalsWhileInForce() {
        var seg = "R" + sfx;
        // in force for December only, so no other journal in the shared database is affected
        approveSegmentChange(Actors.as(chief, () -> segments.proposeSegment(new CoaSegmentService.SegmentInput(seg, "Required test segment", null, 60,
                1, 10, true, LocalDate.of(YEAR, 12, 1), LocalDate.of(YEAR, 12, 31), "test"))));
        approveSegmentChange(Actors.as(chief, () -> segments.proposeValue(new CoaSegmentService.ValueInput(seg, "X1", "Value X1", null, null,
                LocalDate.of(YEAR, 12, 1), null, "test"))));
        var exp = account("7R" + sfx, "EXPENSE", null, true);
        var cash = account("1R" + sfx, "ASSET", null, true);
        var dec = LocalDate.of(YEAR, 12, 5);
        var missing = draft(dec, line(exp, "10.00", null, null), line(cash, null, "10.00", Map.of(seg, "X1")));
        assertThatThrownBy(() -> Actors.as(accountant, () -> journals.submit(missing.id())))
                .satisfies(t -> assertThat(codes(t)).contains("SEGMENT_REQUIRED"));
        var nov = draft(LocalDate.of(YEAR, 11, 5), line(exp, "10.00", null, null), line(cash, null, "10.00", null));
        Actors.as(accountant, () -> journals.submit(nov.id())); // before the segment's start: not required
    }

    @Test
    void accountsAreDeletedOnlyWithAuthorityApprovalAndWhenUnused() {
        var used = account("9U" + sfx, "EXPENSE", null, true);
        var cash = account("9C" + sfx, "ASSET", null, true);
        var error = account("9E" + sfx, "EXPENSE", null, true);
        var d = LocalDate.of(YEAR, 4, 2);
        var j = draft(d, line(used, "5.00", null, null), line(cash, null, "5.00", null));
        Actors.as(accountant, () -> journals.submit(j.id()));
        new WorkflowFixtures(ctx).approve(JournalService.WORKFLOW, j.id(), chief);

        // proper authority: the accountant cannot ask; a used account cannot be deleted at all
        assertThatThrownBy(() -> Actors.as(accountant, () -> chart.requestDelete(error, "created in error"))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> chart.requestDelete(used, "created in error")))
                .satisfies(t -> assertThat(codes(t)).contains("ACCOUNT_IN_USE"));
        assertThat(Actors.as(chief, () -> chart.deletionBlockers(used))).isNotEmpty();
        // the database refuses a delete that did not come through an approved request
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM acct.account WHERE code = :c").param("c", error).update()).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.sql("DELETE v FROM acct.account_version v JOIN acct.account a ON a.id = v.account_id WHERE a.code = :c")
                .param("c", error).update()).isInstanceOf(RuntimeException.class);

        var request = Actors.as(chief, () -> chart.requestDelete(error, "Created in error: duplicate of an existing account"));
        assertThat(request.kind()).isEqualTo("DELETE");
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(ChartService.DELETE_WORKFLOW, request.id(), chief)).isInstanceOf(RuntimeException.class);
        new WorkflowFixtures(ctx).approve(ChartService.DELETE_WORKFLOW, request.id(), controllerUser);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", error).query(Long.class).single()).isZero();
        assertThat(Actors.as(chief, () -> chart.deleted())).anySatisfy(x -> {
            assertThat(x.code()).isEqualTo(error);
            assertThat(x.name()).isEqualTo(error + " test account");
            assertThat(x.requestedBy()).isEqualTo("CC Chief Accountant");
            assertThat(x.approvedBy()).isEqualTo("CC Controller");
        });
        assertThat(Actors.as(chief, () -> chart.changeLog(error))).extracting(ChartService.ChangeLogEntry::kind).contains("DELETE");
        // the code of a deleted account is not reused, and its record cannot be removed
        assertThat(chart.validateCreate(new ChartService.AccountSpec(error, "EXPENSE", "again", null, false, true, false, null, true, EPOCH, "x"),
                java.util.Set.of())).extracting(DomainException.Violation::code).contains("CODE_DELETED");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM acct.account_deleted WHERE account_code = :c").param("c", error).update())
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM acct.account_change WHERE account_code = :c").param("c", error).update())
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void chartVersionsAreScheduledComparedLoggedAndNeverRewritten() {
        var code = account("8V" + sfx, "EXPENSE", null, true);
        var later = LocalDate.now().plusMonths(2).withDayOfMonth(1);
        // a scheduled (future-dated) rename, approved now, in force from its date
        var rename = Actors.as(accountant, () -> chart.requestChange(code, new ChartService.AccountSpec(code, null, "Renamed under a revised chart (test)",
                null, false, null, null, null, null, later, "COA revision (test)")));
        new WorkflowFixtures(ctx).approve(ChartService.WORKFLOW, rename.id(), controllerUser);
        assertThat(Actors.as(accountant, () -> chart.scheduled())).anySatisfy(s -> {
            assertThat(s.code()).isEqualTo(code);
            assertThat(s.effectiveFrom()).isEqualTo(later);
        });
        var diff = Actors.as(accountant, () -> chart.compare(LocalDate.now(), later));
        assertThat(diff).filteredOn(x -> x.code().equals(code)).singleElement().satisfies(x -> {
            assertThat(x.kind()).isEqualTo("RENAMED");
            assertThat(x.nameBefore()).isEqualTo(code + " test account");
            assertThat(x.nameAfter()).isEqualTo("Renamed under a revised chart (test)");
        });
        assertThat(Actors.as(accountant, () -> chart.compare(LocalDate.of(1999, 12, 31), LocalDate.now()))).filteredOn(x -> x.code().equals(code))
                .singleElement().satisfies(x -> assertThat(x.kind()).isEqualTo("ADDED"));
        // the audit log of the account: who asked, who approved
        assertThat(Actors.as(accountant, () -> chart.changeLog(code))).singleElement().satisfies(e -> {
            assertThat(e.requestedBy()).isEqualTo("CC Accountant");
            assertThat(e.decidedBy()).isEqualTo("CC Controller");
            assertThat(e.status()).isEqualTo("APPLIED");
        });
        // history cannot be rewritten at the database
        assertThatThrownBy(() -> jdbc.sql("""
                UPDATE v SET name = N'Rewritten' FROM acct.account_version v JOIN acct.account a ON a.id = v.account_id WHERE a.code = :c""")
                .param("c", code).update()).isInstanceOf(RuntimeException.class);

        // a back-dated change over a hard-closed period is refused (reports already issued would change)
        synchronized (ChartControlIT.class) {
            if (Actors.as(chief, () -> periods.list()).stream().noneMatch(y -> y.yearNo() == 2004)) {
                new AccountingFixtures(ctx).year(chief, 2004);
                var p1 = Actors.as(chief, () -> periods.list()).stream().filter(y -> y.yearNo() == 2004).findFirst().orElseThrow().periods().get(0);
                for (var s : List.of(AccountingPeriod.Status.OPEN, AccountingPeriod.Status.SOFT_CLOSED, AccountingPeriod.Status.HARD_CLOSED)) {
                    Actors.as(chief, () -> periods.transition(p1.id(), s, "test"));
                }
            }
        }
        var old = account("8B" + sfx, "EXPENSE", null, true);
        assertThatThrownBy(() -> Actors.as(accountant, () -> chart.requestChange(old, new ChartService.AccountSpec(old, null, "Back-dated title",
                null, false, null, null, null, null, LocalDate.of(2004, 1, 15), "back-dated"))))
                .satisfies(t -> assertThat(codes(t)).contains("CLOSED_PERIOD"));

        // a chart revision upload shows each account's values before the change
        var revision = "code,name,parent_code,postable,active,effective_from,reason\n" + old + ",Retitled by the revision (test),,,," + later + ",COA revision\n";
        var job = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "ACCOUNT_CHANGES", "revision.csv",
                new ByteArrayInputStream(revision.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).isEqualTo("VALIDATED");
        assertThat(Actors.as(accountant, () -> ImportTestSupport.rows(ctx, job.id()))).singleElement().satisfies(r -> {
            assertThat(r.change()).isEqualTo("UPDATE");
            assertThat(r.before()).containsEntry("name", old + " test account");
        });
    }

    @Test
    void codesAreAlphanumericWithLeadingZerosAndTitlesTakeAtLeast500Characters() throws Exception {
        var code = "0A" + sfx;
        var title = "Long description ".repeat(40).substring(0, 650);
        Actors.as(controllerUser, () -> tx.execute(s -> chart.createUnchecked(new ChartService.AccountSpec(code, "ASSET", title, null, false, true, false,
                null, true, EPOCH, "test"), "COA_ACCOUNT_CREATED")));
        assertThat(Actors.as(accountant, () -> chart.history(code))).singleElement().satisfies(v -> assertThat(v.name()).hasSize(650));
        var xlsx = Actors.as(accountant, () -> {
            try {
                return controller.export(LocalDate.now()).getBody();
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var sheet = wb.getSheetAt(0);
            var found = false;
            for (var row : sheet) {
                var c = row.getCell(0);
                if (c != null && c.getCellType() == CellType.STRING && c.getStringCellValue().equals(code)) {
                    assertThat(row.getCell(2).getStringCellValue()).hasSize(650);
                    found = true;
                }
            }
            assertThat(found).isTrue();
        }
        // a code with letters is accepted by the import's checks; spaces and symbols are not
        assertThat(chart.validateCreate(new ChartService.AccountSpec("AB-" + sfx, "ASSET", "x", null, false, true, false, null, true, EPOCH, "x"),
                java.util.Set.of())).extracting(DomainException.Violation::code).doesNotContain("INVALID_CODE");
        assertThat(chart.validateCreate(new ChartService.AccountSpec("A B" + sfx, "ASSET", "x", null, false, true, false, null, true, EPOCH, "x"),
                java.util.Set.of())).extracting(DomainException.Violation::code).contains("INVALID_CODE");
    }
}
