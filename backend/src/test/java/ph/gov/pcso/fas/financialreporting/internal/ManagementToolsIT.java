package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Column;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Definition;
import ph.gov.pcso.fas.financialreporting.internal.AdHocQuery.Filter;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Kind;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Line;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.shared.reporting.SourceDocuments;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Management tools, TOR 7.1-7.8 (increment 82): the components of a statement line add up to the line, by period and
 * by dates; a journal leads to its source document and the other journals posted from it; the cumulative balance of
 * an account runs across fiscal years; the transaction inquiry finds lines by amount range and transaction number;
 * exports keep numbers as numbers and codes as text. Fiscal years 2145-2146 (synthetic accounts and amounts).
 */
class ManagementToolsIT extends SqlServerIntegrationTest {

    static final int Y1 = 2145;
    static final int Y2 = 2146;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ReportDrilldown drilldown;
    @Autowired
    StatementService statements;
    @Autowired
    TableExport export;
    @Autowired
    AdHocReportService adhoc;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    List<SourceDocuments> sources;

    long chief;
    long controller;
    UUID unit;
    String sfx;
    String cash;
    String rev;
    String exp;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = fx.user("MT Chief Accountant");
        controller = fx.user("MT Controller");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        synchronized (ManagementToolsIT.class) {
            for (var y : List.of(Y1, Y2)) {
                if (ctx.getBean(ph.gov.pcso.fas.accounting.ChartApi.class).fiscalYear(y).isEmpty()) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "MT" + sfx, AccountingFixtures.EPOCH);
        cash = acct.account(controller, "1M" + sfx, "ASSET", null, true, false, null);
        rev = acct.account(controller, "4M" + sfx, "INCOME", null, false, false, null);
        acct.account(controller, rev + "-1", "INCOME", rev, true, false, null);
        acct.account(controller, rev + "-2", "INCOME", rev, true, false, null);
        exp = acct.account(controller, "5M" + sfx, "EXPENSE", null, true, false, null);
    }

    private PostingApi.Posted post(String type, String ref, String event, LocalDate date, String debit, String credit, String amount) {
        var a = new BigDecimal(amount);
        return Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("cashmanagement", type, ref, event, null, date, date, false,
                "Management tools test " + ref, List.of(new PostingApi.Line(debit, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(credit, "OPERATING", unit, null, a, null, null, null))))));
    }

    @Test
    void statementLineComponentsAddUpToTheLineByPeriodAndByDates() {
        post("MT_SALE", "S1-" + sfx, "ISSUED", LocalDate.of(Y1, 3, 5), cash, rev + "-1", "500.00");
        post("MT_SALE", "S2-" + sfx, "ISSUED", LocalDate.of(Y1, 3, 9), cash, rev + "-2", "300.00");
        post("MT_COST", "C1-" + sfx, "PAID", LocalDate.of(Y1, 3, 12), exp, cash, "200.00");
        var code = "MT" + sfx;
        var v = Actors.as(chief, () -> statements.propose(new StatementService.LayoutInput(code, "Synthetic performance (test)", "ACTIVITY",
                LocalDate.of(Y1, 1, 1), List.of(new Line(10, "Revenue", Kind.ACCOUNTS, List.of(rev), null, true),
                        new Line(20, "Expenses", Kind.ACCOUNTS, List.of(exp), null, false),
                        new Line(30, "Surplus", Kind.TOTAL, null, List.of(10, -20), false),
                        new Line(40, "Heading", Kind.HEADER, null, null, false)), "test layout")));
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), controller);
        var all = ReportingDimensions.By.ALL;

        var revenue = Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 10, Y1, 3, null, null, "OPERATING", null, all)));
        assertThat(revenue.amount()).isEqualByComparingTo("800.00");
        assertThat(revenue.componentsTotal()).isEqualByComparingTo("800.00");
        assertThat(revenue.accounts()).extracting(ReportDrilldown.AccountPart::accountCode).containsExactly(rev + "-1", rev + "-2");
        assertThat(revenue.accounts().get(0).amount()).isEqualByComparingTo("500.00");
        assertThat(revenue.accounts().get(0).accountName()).isEqualTo(rev + "-1 test account");
        assertThat(revenue.from()).isEqualTo(LocalDate.of(Y1, 1, 1));
        assertThat(revenue.to()).isEqualTo(LocalDate.of(Y1, 3, 31));
        assertThat(revenue.fundCode()).isEqualTo("OPERATING");

        var surplus = Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 30, Y1, 3, null, null, null, null, all)));
        assertThat(surplus.amount()).isEqualByComparingTo("600.00");
        assertThat(surplus.componentsTotal()).isEqualByComparingTo("600.00");
        assertThat(surplus.lines()).extracting(ReportDrilldown.LinePart::label).containsExactly("Revenue", "Expenses");
        assertThat(surplus.lines().get(1).subtracted()).isTrue();

        // the same line by dates, as the dated reports run it; one office only
        var dated = Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 10, null, null, LocalDate.of(Y1, 3, 1),
                LocalDate.of(Y1, 3, 10), null, unit, all)));
        assertThat(dated.componentsTotal()).isEqualByComparingTo("800.00");

        assertThatThrownBy(() -> Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 40, Y1, 3, null, null, null, null, all))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "NO_AMOUNT");
        assertThatThrownBy(() -> Actors.as(chief, () -> drilldown.line(new ReportDrilldown.LineQuery(code, 99, Y1, 3, null, null, null, null, all))))
                .isInstanceOf(Errors.NotFound.class);
    }

    @Test
    void cumulativeBalanceRunsAcrossFiscalYears() {
        post("MT_SALE", "B0-" + sfx, "ISSUED", LocalDate.of(Y1, 2, 3), cash, rev + "-1", "100.00");
        post("MT_SALE", "B1-" + sfx, "ISSUED", LocalDate.of(Y1, 11, 3), cash, rev + "-1", "1000.00");
        post("MT_COST", "B2-" + sfx, "PAID", LocalDate.of(Y2, 2, 14), exp, cash, "250.00");
        var c = Actors.as(chief, () -> drilldown.cumulative(cash, Y1, 10, Y2, 3, null, null, ReportingDimensions.By.ALL));
        assertThat(c.opening()).isEqualByComparingTo("100.00");
        assertThat(c.totalDebit()).isEqualByComparingTo("1000.00");
        assertThat(c.totalCredit()).isEqualByComparingTo("250.00");
        assertThat(c.closing()).isEqualByComparingTo("850.00");
        assertThat(c.normalBalance()).isEqualTo("DEBIT");
        var nov = c.periods().stream().filter(p -> p.yearNo() == Y1 && p.periodNo() == 11).findFirst().orElseThrow();
        assertThat(nov.opening()).isEqualByComparingTo("100.00");
        assertThat(nov.cumulative()).isEqualByComparingTo("1100.00");
        var feb = c.periods().stream().filter(p -> p.yearNo() == Y2 && p.periodNo() == 2).findFirst().orElseThrow();
        assertThat(feb.credit()).isEqualByComparingTo("250.00");
        assertThat(feb.cumulative()).isEqualByComparingTo("850.00");
        assertThat(feb.rangeMovement()).isEqualByComparingTo("750.00");
        assertThat(c.periods().get(c.periods().size() - 1).yearNo()).isEqualTo(Y2);
        // the summary revenue account gathers its detail accounts
        var revenue = Actors.as(chief, () -> drilldown.cumulative(rev, Y1, 1, Y1, 12, null, unit, ReportingDimensions.By.ALL));
        assertThat(revenue.closing()).isEqualByComparingTo("-1100.00");
        assertThat(revenue.normalBalance()).isEqualTo("CREDIT");
        assertThatThrownBy(() -> Actors.as(chief, () -> drilldown.cumulative(cash, Y2, 3, Y1, 1, null, null, null)))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "INVALID_RANGE");
    }

    @Test
    void journalLeadsToItsSourceDocumentAndTheOtherJournalsPostedFromIt() {
        var ref = "DOC-" + sfx;
        var first = post("MT_DOCUMENT", ref, "APPROVED", LocalDate.of(Y1, 5, 2), exp, cash, "75.00");
        post("MT_DOCUMENT", ref, "CANCELLED", LocalDate.of(Y1, 5, 9), cash, exp, "75.00");
        var views = Actors.as(chief, () -> drilldown.sourcesOfJournal(first.journalId()));
        assertThat(views).hasSize(1);
        var v = views.get(0);
        assertThat(v.sourceType()).isEqualTo("MT_DOCUMENT");
        assertThat(v.sourceRef()).isEqualTo(ref);
        assertThat(v.module()).isEqualTo("cashmanagement");
        assertThat(v.document()).isNull(); // no module names this test type
        assertThat(v.journals()).extracting(ReportDrilldown.JournalRef::event).containsExactly("APPROVED", "CANCELLED");
        assertThat(v.journals().get(0).amount()).isEqualByComparingTo("75.00");
        assertThat(Actors.as(chief, () -> drilldown.source("MT_DOCUMENT", ref)).journals()).hasSize(2);
        // the modules name their documents: vouchers, receipts, deposits, bills, checks, inspection reports, requisitions
        assertThat(sources.stream().flatMap(s -> s.sourceTypes().stream()))
                .contains("DISBURSEMENT_VOUCHER", "CASH_RECEIPT", "DEPOSIT", "BILL", "CHECK", "IAR", "RIS");
        assertThat(sources.stream().filter(s -> s.sourceTypes().contains("DISBURSEMENT_VOUCHER")).findFirst().orElseThrow()
                .find("DISBURSEMENT_VOUCHER", "NO-SUCH-" + sfx)).isEmpty();
    }

    @Test
    void transactionInquiryFindsLinesByAmountRangeAndNumberAndExportsToExcel() throws Exception {
        var p = post("MT_SALE", "Q1-" + sfx, "ISSUED", LocalDate.of(Y1, 6, 6), cash, rev + "-2", "4321.00");
        post("MT_SALE", "Q2-" + sfx, "ISSUED", LocalDate.of(Y1, 6, 7), cash, rev + "-2", "12.00");
        var def = new Definition("GL_LINES", List.of(new Column("journalNo", null, null), new Column("accountCode", null, null),
                new Column("lineAmount", null, null), new Column("importBatch", null, null), new Column("journalId", null, null)),
                List.of(new Filter("accountCode", "STARTS_WITH", List.of(rev)), new Filter("lineAmount", "BETWEEN", List.of("4000", "5000"))), List.of());
        var r = Actors.as(chief, () -> adhoc.run(new AdHocReportService.RunRequest(def, LocalDate.of(Y1, 6, 1), LocalDate.of(Y1, 6, 30))));
        assertThat(r.rows()).hasSize(1);
        assertThat(r.rows().get(0).get(0)).isEqualTo(p.journalNo());
        assertThat(r.rows().get(0).get(3)).isNull(); // posted by a module, not uploaded
        assertThat(r.rows().get(0).get(4)).isEqualTo(p.journalId().toString());
        var byNumber = new Definition("GL_LINES", def.columns(), List.of(new Filter("journalNo", "EQ", List.of(p.journalNo())),
                new Filter("importBatch", "BLANK", List.of())), List.of());
        assertThat(Actors.as(chief, () -> adhoc.run(new AdHocReportService.RunRequest(byNumber, LocalDate.of(Y1, 6, 1), LocalDate.of(Y1, 6, 30)))).rows()).hasSize(2);

        var file = Actors.as(chief, () -> adhoc.exportXlsx(new AdHocReportService.RunRequest(def, LocalDate.of(Y1, 6, 1), LocalDate.of(Y1, 6, 30))));
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(file.content()))) {
            var sheet = wb.getSheetAt(0);
            var row = sheet.getRow(sheet.getLastRowNum() - (sheet.getRow(sheet.getLastRowNum()).getCell(0).getStringCellValue().equals("Total") ? 1 : 0));
            assertThat(row.getCell(1).getCellType()).isEqualTo(CellType.STRING);
            assertThat(row.getCell(1).getStringCellValue()).isEqualTo(rev + "-2");
            assertThat(row.getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(row.getCell(2).getNumericCellValue()).isEqualTo(4321.0);
        }
    }

    @Test
    void savedInquiriesAsTheDemoSavesThemRunAgain() {
        var support = new ManagementToolsTestSupport(ctx);
        var filters = List.of(List.<String[]>of(new String[] {"importBatch", "NOT_BLANK"}),
                List.of(new String[] {"accountType", "IN", "EXPENSE"}, new String[] {"lineAmount", "GTE", "50000"}),
                List.of(new String[] {"sourceModule", "EQ", "accountspayable"}, new String[] {"approvedBy", "CONTAINS", "Dina"}));
        for (int i = 0; i < filters.size(); i++) {
            var f = filters.get(i);
            var id = support.savedInquiry(chief, "Inquiry " + i + " " + sfx, f);
            var saved = Actors.as(chief, () -> adhoc.saved()).stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow();
            assertThat(saved.shared()).isTrue();
            assertThat(saved.dataset()).isEqualTo("GL_LINES");
            Actors.as(chief, () -> adhoc.run(new AdHocReportService.RunRequest(saved.definition(), LocalDate.of(Y1, 1, 1), LocalDate.of(Y1, 12, 31))));
        }
    }

    @Test
    void screenExportKeepsNumbersAsNumbersAndCodesAsText() throws Exception {
        var request = new TableExport.Request("Trial balance (test)", "As of June 30", "xlsx", List.of(new TableExport.Sheet("Trial balance",
                List.of(new TableExport.Column("Account", "TEXT"), new TableExport.Column("Debit", "AMOUNT"), new TableExport.Column("Date", "DATE"),
                        new TableExport.Column("Share", "PERCENT")),
                List.of(List.of("0012", 1234.5, "2145-06-30", 0.125), java.util.Arrays.asList("10101010", null, "", 0.5)))));
        var x = Actors.as(chief, () -> export.export(request));
        assertThat(x.fileName()).startsWith("trial-balance-test-").endsWith(".xlsx");
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(x.content()))) {
            var sheet = wb.getSheet("Trial balance");
            var header = sheet.getRow(4);
            assertThat(header.getCell(0).getStringCellValue()).isEqualTo("Account");
            var first = sheet.getRow(5);
            assertThat(first.getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(first.getCell(0).getStringCellValue()).isEqualTo("0012");
            assertThat(first.getCell(1).getNumericCellValue()).isEqualTo(1234.5);
            assertThat(first.getCell(2).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.of(2145, 6, 30));
            assertThat(first.getCell(3).getNumericCellValue()).isEqualTo(0.125);
            assertThat(sheet.getRow(6).getCell(0).getStringCellValue()).isEqualTo("10101010");
        }
        var csv = new String(Actors.as(chief, () -> export.export(new TableExport.Request("Trial balance (test)", null, "csv", request.sheets()))).content(),
                StandardCharsets.UTF_8);
        assertThat(csv).contains("\"0012\",1234.5,\"2145-06-30\",0.125");
        assertThatThrownBy(() -> Actors.as(chief, () -> export.export(new TableExport.Request("x", null, "pdf", request.sheets()))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "EXPORT_FORMAT");
        assertThatThrownBy(() -> Actors.as(chief, () -> export.export(new TableExport.Request("x", null, "xlsx", List.of()))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "NOTHING_TO_EXPORT");
    }
}
