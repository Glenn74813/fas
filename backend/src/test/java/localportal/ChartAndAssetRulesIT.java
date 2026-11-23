package localportal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import ph.gov.pcso.fas.FasApplication;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.cashmanagement.internal.CashDemoSupport;
import ph.gov.pcso.fas.financialreporting.internal.StatementTestSupport;
import ph.gov.pcso.fas.fixedassets.internal.FaTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.time.BusinessClock;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 53 on the demo data: contra accounts and the code structure of the chart, statement layouts that cannot
 * count an account twice, funds added by approval, petty cash limits, and the depreciation rules of the GAM (start by
 * the 15th, land not depreciated, change in estimate, impairment reversal).
 */
@SpringBootTest(classes = FasApplication.class)
@Import(LocalPortalConfig.class)
@Testcontainers(disabledWithoutDocker = true)
@Tag("db")
class ChartAndAssetRulesIT {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplicationContext ctx;

    private long user(String name) {
        return jdbc.sql("SELECT id FROM iam.fas_user WHERE display_name = :n").param("n", name).query(Long.class).single();
    }

    private static String code(Runnable work) {
        try {
            work.run();
        } catch (Throwable t) {
            for (var c = t; c != null; c = c.getCause()) {
                if (c instanceof DomainException e) {
                    return e.code();
                }
            }
            throw t;
        }
        return null;
    }

    @Test
    void contraAccountsAreCreditNormalAndCodesFollowTheStructure() {
        var acct = new AccountingFixtures(ctx);
        long ben = user("Ben Accountant");
        assertThat(acct.normalBalance(ben, "10605021")).as("accumulated depreciation, ICT equipment").isEqualTo("CREDIT");
        assertThat(acct.normalBalance(ben, "10605020")).isEqualTo("DEBIT");
        // the demo approves acct.code-structure: 1, 3, 5 or 8 digits, type by the first digit, children under their parent
        assertThat(acct.accountProblems("1060502099", "ASSET", "10605")).contains("CODE_STRUCTURE");
        assertThat(acct.accountProblems("20605099", "ASSET", "10605")).contains("CODE_STRUCTURE");
        assertThat(acct.accountProblems("10605099", "ASSET", "10605")).doesNotContain("CODE_STRUCTURE");
    }

    @Test
    void aLayoutCannotCountAnAccountTwice() {
        var statements = new StatementTestSupport(ctx);
        long carla = user("Carla Chief Accountant");
        var from = LocalDate.of(2000, 1, 1);
        assertThat(statements.proposeProblems(carla, "T-UNKNOWN", from, List.of(List.of("99999999")))).contains("UNKNOWN_ACCOUNT");
        assertThat(statements.proposeProblems(carla, "T-TWICE", from, List.of(List.of("10605"), List.of("10605020")))).contains("COUNTED_TWICE");
        assertThat(statements.proposeProblems(carla, "T-SAME", from, List.of(List.of("10605020"), List.of("10605020")))).contains("COUNTED_TWICE");
    }

    @Test
    void aFundIsAddedOnceApproved() {
        var org = new OrgFixtures(ctx);
        var id = org.fundRequest(ctx, user("Carla Chief Accountant"), "TEST_FUND", "Test fund", "Test resolution");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM org.fund WHERE code = 'TEST_FUND'").query(Integer.class).single()).isZero();
        new WorkflowFixtures(ctx).approve(OrgFixtures.fundWorkflow(), id, user("Dante Controller"));
        assertThat(jdbc.sql("SELECT active FROM org.fund WHERE code = 'TEST_FUND'").query(Boolean.class).single()).isTrue();
        // the demo's Printing Cost Fund still waits for approval
        assertThat(jdbc.sql("SELECT status FROM org.fund_request WHERE code = 'PRINTING_COST'").query(String.class).single()).isEqualTo("PENDING");
    }

    @Test
    void pettyCashLimitsAreEnforced() {
        var cash = new CashDemoSupport(ctx);
        long uma = user("Uma Petty Cash Custodian");
        var fund = jdbc.sql("SELECT TOP 1 public_id FROM cash.petty_cash_fund WHERE status = 'ACTIVE' ORDER BY id").query(UUID.class).single();
        var today = ctx.getBean(BusinessClock.class).today();
        assertThat(code(() -> cash.pcv(uma, fund, today, "Demo Hardware", "Tools", "50203990", "15500.00"))).isEqualTo("PETTY_CASH_LIMIT");
        assertThat(code(() -> cash.pcv(uma, fund, today, "Demo Hardware", "Tools", "50101010", "100.00"))).isEqualTo("PETTY_CASH_EXCLUDED");
        cash.pcv(uma, fund, today, "Split Test Supplier", "Paint, first half", "50203990", "900.00");
        assertThat(code(() -> cash.pcv(uma, fund, today, "Split Test Supplier", "Paint, second half", "50203990", "14500.00")))
                .isEqualTo("PETTY_CASH_SPLIT");
    }

    @Test
    void landIsNotDepreciatedAndEstimatesAndImpairmentsCanBeRevised() {
        long pat = user("Pat Property Officer");
        long ray = user("Ray Property Approver");
        long carla = user("Carla Chief Accountant");
        long ben = user("Ben Accountant");
        var fa = new FaTestSupport(ctx);
        var land = jdbc.sql("SELECT public_id FROM fa.asset WHERE serial_no = 'TCT-DEMO-0001'").query(UUID.class).single();
        assertThat(fa.depreciationStart(pat, land)).isNull();

        // impairment of the land, then its reversal capped at the loss recognized
        assertThat(fa.impair(ben, carla, land, "15000000.00", "Appraisal report (test)")).isEqualByComparingTo("3000000.00");
        assertThat(fa.impair(ben, carla, land, "19000000.00", "Re-appraisal report (test)")).isEqualByComparingTo("0.00");

        // a change in estimate of a depreciated asset with nothing left to depreciate first: a new opening asset
        var today = ctx.getBean(BusinessClock.class).today();
        var ho = jdbc.sql("SELECT public_id FROM org.org_unit WHERE code = 'HO'").query(UUID.class).single();
        var laptop = fa.approvedOpening(pat, ray, "ICT", "Laptop for the estimate test", "EST-T1", "60000.00", today, "OPERATING", ho, "Office");
        assertThat(fa.reviseEstimate(pat, carla, laptop, 84, "3000.00", "Engineering assessment (test)")).isEqualTo(84);
        assertThat(jdbc.sql("SELECT estimate_revised FROM fa.asset WHERE serial_no = 'EST-T1'").query(Boolean.class).single()).isTrue();
        assertThat(jdbc.sql("SELECT residual_value FROM fa.asset WHERE serial_no = 'EST-T1'").query(BigDecimal.class).single()).isEqualByComparingTo("3000.00");
    }
}
