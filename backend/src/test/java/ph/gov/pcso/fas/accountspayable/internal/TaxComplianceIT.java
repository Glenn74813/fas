package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Accounts payable tax compliance (TOR 11.2-11.10) against SQL Server: exemptions from withholding, DST and LGU share
 * computations with maker-checker and their vouchers, BIR returns and the alphalist file from approved vouchers,
 * remittance reports, confidential TINs, per-voucher BIR 2307, per-fund reports and barcode lookup. Amounts, codes and
 * names are synthetic test data. Each test uses its own month with no other sales or vouchers.
 */
@Tag("TOR-11.2")
@Tag("TOR-11.3")
@Tag("TOR-11.4")
@Tag("TOR-11.5")
@Tag("TOR-11.6")
@Tag("TOR-11.7")
@Tag("TOR-11.8")
@Tag("TOR-11.9")
@Tag("TOR-11.10")
class TaxComplianceIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    TaxExemptionService exemptions;
    @Autowired
    TaxComputationService computations;
    @Autowired
    BirReturnsService returns;
    @Autowired
    RemittanceReports remittances;
    @Autowired
    ApScanService scans;
    @Autowired
    ApFundReports funds;
    @Autowired
    Bir2307Service certificates;
    @Autowired
    VoucherService vouchers;
    @Autowired
    ConfigLookup config;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;

    long clerk, chief, controller, supplierAdmin, supplierApprover;
    String sfx;
    UUID unit;
    long unitId;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (TaxComplianceIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            for (var code : List.of("50215010", "50214030", "50299990")) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", code).query(Long.class).single() == 0) {
                    acct.account(controller, code, "EXPENSE", null, true, false, null);
                }
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '20201020'").query(Long.class).single() == 0) {
                acct.account(controller, "20201020", "LIABILITY", null, true, false, null);
            }
            if (config.effective("ap.withholding-agent", AccountingFixtures.EPOCH).isEmpty()) {
                new ConfigTestSupport(ctx).approved(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"), "ap.withholding-agent",
                        "{\"tin\":\"000111222000\",\"name\":\"Synthetic Withholding Agent (test)\",\"address\":\"1 Test Avenue\",\"zip\":\"1550\","
                                + "\"signatoryName\":\"Test Signatory\",\"signatoryTin\":\"999888777000\",\"signatoryTitle\":\"Chief Accountant (test)\"}",
                        AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM sup.supplier WHERE code = 'BIR'").query(Long.class).single() == 0) {
                new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "BIR", "Bureau of Internal Revenue (test)", "000000000000", null, null);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "TX" + sfx, AccountingFixtures.EPOCH);
        unitId = jdbc.sql("SELECT id FROM org.org_unit WHERE public_id = :p").param("p", unit).query(Long.class).single();
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    /** A month between 2003 and 2012 with no sales and no vouchers yet, so the test's figures are its own. */
    private YearMonth freeMonth() {
        var random = new java.util.Random(System.nanoTime());
        for (int i = 0; i < 200; i++) {
            var m = YearMonth.of(2003 + random.nextInt(10), 1 + random.nextInt(12));
            var used = jdbc.sql("""
                    SELECT (SELECT COUNT(*) FROM rev.sales_line WHERE business_date BETWEEN :f AND :t)
                         + (SELECT COUNT(*) FROM ap.disbursement_voucher WHERE dv_date BETWEEN :qf AND :qt)
                         + (SELECT COUNT(*) FROM ap.tax_computation WHERE period_month = :f)""")
                    .param("f", m.atDay(1)).param("t", m.atEndOfMonth())
                    .param("qf", LocalDate.of(m.getYear(), (m.getMonthValue() - 1) / 3 * 3 + 1, 1))
                    .param("qt", LocalDate.of(m.getYear(), (m.getMonthValue() - 1) / 3 * 3 + 1, 1).plusMonths(3).minusDays(1)).query(Long.class).single();
            if (used == 0) {
                return m;
            }
        }
        throw new IllegalStateException("no free month");
    }

    private UUID supplier(String code, String category) {
        return new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, code + sfx, "Synthetic Payee " + code + sfx,
                "7" + String.format("%08d", Long.parseLong(sfx)) + String.format("%05d", BRANCH.incrementAndGet() % 100_000), category, null);
    }

    private static final java.util.concurrent.atomic.AtomicInteger BRANCH = new java.util.concurrent.atomic.AtomicInteger();

    private long agent(String code) {
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO ar.agent (public_id, agency_code, agency_name, branch_unit_id, agent_type, status, created_at, updated_at, row_version)
                VALUES (:id, :c, :n, :u, 'INDIVIDUAL', 'ACTIVE', SYSUTCDATETIME(), SYSUTCDATETIME(), 0)""").param("id", id).param("c", code)
                .param("n", "Synthetic outlet " + code).param("u", unitId).update();
        return jdbc.sql("SELECT id FROM ar.agent WHERE public_id = :p").param("p", id).query(Long.class).single();
    }

    /** One sales line with its Charity Fund share (net of deductions) as the revenue upload would leave them. */
    private void sale(long agent, String game, LocalDate date, String gross, String charityNet) {
        var id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO rev.sales_line (public_id, import_job, business_date, draw_date, sales_type, game_code, agent_id, branch_unit_id, gross_sales,
                                            deductions, net_due, rule_version, created_at, row_version)
                VALUES (:id, 'TEST', :d, :d, 'DRAWN', :g, :a, :u, :gross, 0, :gross, NEWID(), SYSUTCDATETIME(), 0)""").param("id", id).param("d", date)
                .param("g", game).param("a", agent).param("u", unitId).param("gross", new BigDecimal(gross)).update();
        jdbc.sql("""
                INSERT INTO rev.allocation_line (sales_line_id, fund_code, category, rate, gross_share, deduction_share, net_share)
                SELECT id, 'CHARITY', 'CHARITY', 0.30, :n, 0, :n FROM rev.sales_line WHERE public_id = :id""").param("n", new BigDecimal(charityNet))
                .param("id", id).update();
    }

    private void game(String code, String productLine) {
        jdbc.sql("""
                INSERT INTO rev.game (public_id, code, name, product_line, active, created_by, created_at, row_version)
                VALUES (NEWID(), :c, :n, :p, 1, :u, SYSUTCDATETIME(), 0)""").param("c", code).param("n", "Synthetic game " + code).param("p", productLine)
                .param("u", chief).update();
    }

    @Test
    void anApprovedExemptionCertificateStopsTheWithholdingItCovers() {
        var table = TaxDefaults.withholding(config, new ObjectMapper(), today).value();
        var category = table.get(0).categories().get(0);
        var payee = supplier("EX", category);
        // a budget for the office, so the voucher's preview has its budget check
        var fx = new IdentityFixtures(ctx);
        long budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,TX" + sfx + ",50299990,100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "BUDGET_LINES", "tx" + sfx + ".csv",
                new java.io.ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id()));
        new ph.gov.pcso.fas.workflow.internal.WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), user(fx, "Budget Approver", "BUDGET_APPROVER"));
        var dv = new ApTestSupport(ctx).draft(clerk, "OPERATING", unit, payee, today, "Synthetic purchase", "INV-EX" + sfx, "50299990", "11200.00");
        assertThat(Actors.as(clerk, () -> vouchers.preview(dv)).taxAmount()).isPositive();

        var e = Actors.as(clerk, () -> exemptions.record(new TaxExemptionService.Input(payee, "CTE-" + sfx, "Bureau of Internal Revenue",
                "NIRC Sec. 30 (synthetic)", List.of(), today.minusDays(1), today.plusYears(1))));
        assertThat(e.status()).isEqualTo("PENDING");
        // pending: still withheld; the recorder cannot approve it
        assertThat(Actors.as(clerk, () -> vouchers.preview(dv)).taxAmount()).isPositive();
        assertThatThrownBy(() -> Actors.as(clerk, () -> exemptions.decide(e.id(), "APPROVE", null))).isInstanceOf(Errors.Forbidden.class);
        Actors.as(chief, () -> exemptions.decide(e.id(), "APPROVE", null));
        assertThat(Actors.as(clerk, () -> vouchers.preview(dv)).taxAmount()).isZero();

        Actors.as(controller, () -> exemptions.decide(e.id(), "REVOKE", "Certificate withdrawn by BIR (synthetic)"));
        assertThat(Actors.as(clerk, () -> vouchers.preview(dv)).taxAmount()).isPositive();
    }

    @Test
    void dstIsComputedFromTheMonthsReceiptsApprovedByAnotherPersonAndVoucheredToBir() {
        var month = freeMonth();
        var game = "TD" + sfx;
        game(game, "LOTTO");
        sale(agent("TDA" + sfx), game, month.atDay(5), "20000.00", "6000.00");
        sale(agent("TDB" + sfx), game, month.atDay(20), "4000.00", "1200.00");

        var preview = Actors.as(clerk, () -> computations.preview("DST", month.toString()));
        assertThat(preview.legalDefault()).isEqualTo(config.effective(TaxDefaults.DST_KEY, month.atEndOfMonth()).isEmpty());
        assertThat(preview.lines()).singleElement().satisfies(l -> {
            assertThat(l.base()).isEqualByComparingTo("1200"); // 24,000 / P20
            assertThat(l.rate()).isEqualByComparingTo("4.00");
            assertThat(l.amount()).isEqualByComparingTo("4800.00");
        });
        assertThat(preview.dueDate()).isEqualTo(month.atEndOfMonth().plusDays(5));

        var c = Actors.as(clerk, () -> computations.prepare("DST", month.toString()));
        assertThatThrownBy(() -> Actors.as(clerk, () -> computations.prepare("DST", month.toString()))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> computations.generateVouchers(c.id(), unit))).isInstanceOf(Errors.Conflict.class);
        Actors.as(chief, () -> computations.decide(c.id(), true, null));
        var done = Actors.as(clerk, () -> computations.generateVouchers(c.id(), unit));
        assertThat(done.status()).isEqualTo("VOUCHERED");
        var dv = Actors.as(clerk, () -> vouchers.get(done.lines().get(0).voucherId()));
        assertThat(dv.grossAmount()).isEqualByComparingTo("4800.00");
        assertThat(dv.supplierCode()).isEqualTo("BIR");
        assertThat(dv.lines()).singleElement().satisfies(l -> assertThat(l.accountCode()).isEqualTo("50215010"));
        assertThat(Actors.as(clerk, () -> computations.form2000(c.id())).taxDue()).isEqualByComparingTo("4800.00");
    }

    @Test
    void lguSharesGoToTheOutletsCityOrMunicipalityAndItsProvinceOneVoucherEach() {
        var month = freeMonth();
        var game = "TL" + sfx;
        game(game, "LOTTO");
        var a1 = agent("TLA" + sfx);
        var a2 = agent("TLB" + sfx);
        sale(a1, game, month.atDay(3), "10000.00", "3000.00");
        sale(a2, game, month.atDay(4), "4000.00", "1000.00");
        // an outlet with no LGU stops the computation from being prepared
        assertThatThrownBy(() -> Actors.as(clerk, () -> computations.prepare("LGU", month.toString())))
                .isInstanceOf(Errors.RuleViolation.class).hasMessageContaining("TLA" + sfx);

        var province = Actors.as(clerk, () -> computations.saveLgu(null, new TaxComputationService.LguInput("P" + sfx, "Synthetic Province " + sfx, "PROVINCE",
                null, "Region T", supplier("LP", null))));
        var town = Actors.as(clerk, () -> computations.saveLgu(null, new TaxComputationService.LguInput("M" + sfx, "Synthetic Town " + sfx, "MUNICIPALITY",
                province.id(), "Region T", supplier("LM", null))));
        var city = Actors.as(clerk, () -> computations.saveLgu(null, new TaxComputationService.LguInput("C" + sfx, "Synthetic City " + sfx, "CITY",
                null, "Region T", supplier("LC", null))));
        assertThatThrownBy(() -> Actors.as(clerk, () -> computations.saveLgu(null, new TaxComputationService.LguInput("X" + sfx, "No province", "MUNICIPALITY",
                null, null, null)))).isInstanceOf(Errors.RuleViolation.class);
        Actors.as(clerk, () -> computations.assignAgents(town.id(), List.of("TLA" + sfx)));
        Actors.as(clerk, () -> computations.assignAgents(city.id(), List.of("TLB" + sfx)));

        var c = Actors.as(clerk, () -> computations.prepare("LGU", month.toString()));
        assertThat(c.amount()).isEqualByComparingTo("200.00"); // 3,000 x 3% + 3,000 x 2% + 1,000 x 5%
        assertThat(lguAmount(c, town.name())).isEqualByComparingTo("90.00");
        assertThat(lguAmount(c, province.name())).isEqualByComparingTo("60.00");
        assertThat(lguAmount(c, city.name())).isEqualByComparingTo("50.00");
        assertThatThrownBy(() -> Actors.as(clerk, () -> computations.decide(c.id(), true, null))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(chief, () -> computations.decide(c.id(), false, " "))).isInstanceOf(Errors.RuleViolation.class);
        Actors.as(chief, () -> computations.decide(c.id(), true, null));
        var done = Actors.as(clerk, () -> computations.generateVouchers(c.id(), unit));
        var dvs = done.lines().stream().map(TaxComputationService.Line::voucherId).distinct().toList();
        assertThat(dvs).hasSize(3);
        for (var id : dvs) {
            var v = Actors.as(clerk, () -> vouchers.get(id));
            assertThat(v.fundCode()).isEqualTo("CHARITY");
            assertThat(v.status()).isEqualTo("DRAFT");
        }
    }

    private static BigDecimal lguAmount(TaxComputationService.Computation c, String lgu) {
        return c.lines().stream().filter(l -> lgu.equals(l.lguName())).map(TaxComputationService.Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** An approved voucher with one tax withheld, as the voucher flow leaves it (inserted: the flow itself is PayablesAndChecksIT's). */
    private UUID approvedVoucher(UUID supplier, String fund, LocalDate date, String code, String base, String tax) {
        var id = UUID.randomUUID();
        var gross = new BigDecimal(base);
        var t = new BigDecimal(tax);
        jdbc.sql("""
                INSERT INTO ap.disbursement_voucher (public_id, dv_no, fund_code, org_unit_id, supplier_id, payee_name, dv_date, particulars, gross_amount,
                                                     tax_amount, net_amount, status, prepared_by, prepared_at, approved_by, approved_at, row_version)
                SELECT :id, :no, :fund, :unit, s.id, s.name, :d, N'Synthetic approved voucher', :g, :t, :n, 'APPROVED', :p, SYSUTCDATETIME(), :a, SYSUTCDATETIME(), 0
                FROM sup.supplier s WHERE s.public_id = :s""").param("id", id).param("no", "TX-" + sfx + "-" + date + "-" + code).param("fund", fund)
                .param("unit", unitId).param("d", date).param("g", gross).param("t", t).param("n", gross.subtract(t)).param("p", clerk).param("a", chief)
                .param("s", supplier).update();
        jdbc.sql("""
                INSERT INTO ap.dv_tax (dv_id, tax_code, description, base_amount, rate, amount)
                SELECT id, :c, N'Synthetic tax', :b, 0.01, :t FROM ap.disbursement_voucher WHERE public_id = :id""").param("c", code).param("b", gross)
                .param("t", t).param("id", id).update();
        return id;
    }

    @Test
    void withholdingReturnsAlphalistAndCertificatesComeFromApprovedVouchersAndTinsStayConfidential() {
        var month = freeMonth();
        var q = (month.getMonthValue() - 1) / 3 + 1;
        var first = YearMonth.of(month.getYear(), q * 3 - 2);
        var table = TaxDefaults.withholding(config, new ObjectMapper(), first.atEndOfMonth()).value();
        var entry = table.stream().filter(e -> "EXPANDED".equals(e.sectionOrDefault())).findFirst().orElseThrow();
        var payee = supplier("RT", null);
        var dv1 = approvedVoucher(payee, "OPERATING", first.atDay(10), entry.code(), "10000.00", "100.00");
        approvedVoucher(payee, "PRIZE", first.plusMonths(1).atDay(10), entry.code(), "20000.00", "200.00");
        approvedVoucher(payee, "CHARITY", first.plusMonths(2).atDay(10), entry.code(), "5000.00", "50.00");

        var m1 = Actors.as(clerk, () -> returns.monthly(first.getYear(), first.getMonthValue(), "E"));
        assertThat(m1.form()).isEqualTo("0619-E");
        assertThat(m1.totalTax()).isEqualByComparingTo("100.00");
        assertThat(m1.dueDate()).isEqualTo(first.plusMonths(1).atDay(10));
        var eq = Actors.as(clerk, () -> returns.quarterly(first.getYear(), q, "E"));
        assertThat(eq.form()).isEqualTo("1601-EQ");
        assertThat(eq.totalTax()).isEqualByComparingTo("350.00");
        assertThat(eq.remitted()).isEqualByComparingTo("300.00");
        assertThat(eq.stillDue()).isEqualByComparingTo("50.00");
        assertThat(eq.rows()).singleElement().satisfies(r -> assertThat(r.atc()).isEqualTo(entry.atcOrCode()));
        assertThat(eq.dueDate()).isEqualTo(first.plusMonths(3).atEndOfMonth());

        // the clerk sees masked TINs and cannot download the file; the chief accountant can, and the download is logged
        var masked = Actors.as(clerk, () -> returns.alphalist(first.getYear(), q, "E"));
        assertThat(masked.tinsMasked()).isTrue();
        assertThat(masked.rows()).singleElement().satisfies(r -> assertThat(r.tin()).startsWith("******"));
        assertThatThrownBy(() -> Actors.as(clerk, () -> returns.alphalistFile(first.getYear(), q, "E", "dat"))).isInstanceOf(Errors.Forbidden.class);
        var file = Actors.as(chief, () -> returns.alphalistFile(first.getYear(), q, "E", "dat"));
        var text = new String(file.content(), StandardCharsets.UTF_8);
        assertThat(text).startsWith("HQAP,H1601EQ,000111222,").contains("D1,1601EQ,1,7" + String.format("%08d", Long.parseLong(sfx)))
                .contains("C1,1601EQ,000111222,000," + String.format("%02d/%d", q * 3, first.getYear()) + ",35000.00,350.00");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'ALPHALIST_DOWNLOADED'").query(Long.class).single()).isPositive();

        // the certificate of one voucher holds that voucher only
        var c = Actors.as(clerk, () -> certificates.voucherCertificate(dv1));
        assertThat(c.expandedTotal().taxWithheld()).isEqualByComparingTo("100.00");
        assertThat(Actors.as(clerk, () -> certificates.certificate(payee, first.getYear(), q)).expandedTotal().taxWithheld()).isEqualByComparingTo("350.00");

        // the voucher's number finds it by barcode, and prints as one
        var dvNo = "TX-" + sfx + "-" + first.atDay(10) + "-" + entry.code();
        assertThat(Actors.as(clerk, () -> scans.scan(dvNo))).singleElement().satisfies(m -> assertThat(m.link()).isEqualTo("/payables?id=" + dv1));
        assertThat(ApScanService.barcode(dvNo)).startsWith("data:image/png;base64,");
        assertThatThrownBy(() -> Actors.as(clerk, () -> scans.scan("NO-SUCH-" + sfx))).isInstanceOf(Errors.NotFound.class);

        var byFund = Actors.as(clerk, () -> funds.byFund(first.plusMonths(2).atEndOfMonth(), first.atDay(1), first.plusMonths(2).atEndOfMonth()));
        assertThat(byFund.funds()).extracting(ApFundReports.FundRow::fundCode).contains("CHARITY", "PRIZE", "OPERATING");
        assertThat(byFund.funds()).filteredOn(f -> f.fundCode().equals("PRIZE")).singleElement()
                .satisfies(f -> assertThat(f.withheldInPeriod()).isGreaterThanOrEqualTo(new BigDecimal("200.00")));
    }

    @Test
    void remittanceReportsListWhatWasWithheldForTheAgencyInItsColumns() {
        var a = new BigDecimal("1234.50");
        var expense = "50299990";
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "PAYROLL", "GSIS" + sfx, "POSTED", null, today, today, false,
                "Payroll deductions (synthetic)", List.of(new PostingApi.Line(expense, "OPERATING", unit, a, null, "Salaries", null, null),
                        new PostingApi.Line("20201020", "OPERATING", unit, null, a, "GSIS premium BP-" + sfx, null, null))))));
        var agencies = Actors.as(clerk, () -> remittances.agencies(today));
        assertThat(agencies).extracting(RemittanceReports.AgencyView::code).contains("BIR", "GSIS", "PAGIBIG", "PHILHEALTH");
        var r = Actors.as(clerk, () -> remittances.report("GSIS", YearMonth.from(today).toString()));
        assertThat(r.columns()).contains("payee", "amount");
        assertThat(r.rows()).anySatisfy(row -> {
            assertThat(row.amount()).isEqualByComparingTo("1234.50");
            assertThat(row.values().get("description")).isEqualTo("GSIS premium BP-" + sfx);
        });
        assertThat(r.withheld()).isGreaterThanOrEqualTo(a);
        assertThat(r.masked()).isTrue();
        assertThatThrownBy(() -> Actors.as(clerk, () -> remittances.file("GSIS", YearMonth.from(today).toString()))).isInstanceOf(Errors.Forbidden.class);
        var f = Actors.as(controller, () -> remittances.file("GSIS", YearMonth.from(today).toString()));
        assertThat(new String(f.content(), StandardCharsets.UTF_8)).contains("1234.50");
    }
}
