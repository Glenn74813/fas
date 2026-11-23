package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.revenueallocation.internal.RevTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Shared setup for the accounts receivable ITs: users in the AR roles, the posting rules and settings (set up once,
 * since they are global keys), and a fresh area / region / branch with a collecting and a Charity account per test.
 * Everything is synthetic test data, not PCSO's.
 */
abstract class ArItBase extends SqlServerIntegrationTest {


    static final String GAME = "ARIT_GAME";
    // Synthetic ratios: the Operating Fund is split into an operating and a printing-cost category and bears the deductions.
    static final String RULES = """
            [{"game":"ARIT_GAME","rounding":"HALF_UP","deductionsBorneBy":"OPERATING/OPERATING","shares":[
              {"fund":"PRIZE","category":"PRIZE","rate":0.55},{"fund":"CHARITY","category":"CHARITY","rate":0.30},
              {"fund":"OPERATING","category":"OPERATING","rate":0.12},{"fund":"OPERATING","category":"PRINTING","rate":0.03}]}]""";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    AgentService agents;
    @Autowired
    ReceivableService receivables;
    @Autowired
    RemittanceService remittances;
    @Autowired
    AllocatedTransferService transfers;
    @Autowired
    WriteOffService writeOffs;
    @Autowired
    JdbcClient jdbc;

    long revAcct, arAcct, arSup, chief, controller, treasurer, treasuryOfficer, cfgMaker, cfgApprover;
    String sfx, branchCode, areaCode;
    UUID branch, collecting, charityAccount;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    RevTestSupport rev;

    @BeforeEach
    void setUpAr() {
        var fx = new IdentityFixtures(ctx);
        revAcct = user(fx, "Revenue Accountant", "REVENUE_ACCOUNTANT");
        arAcct = user(fx, "AR Accountant", "AR_ACCOUNTANT");
        arSup = user(fx, "AR Supervisor", "AR_SUPERVISOR");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        treasurer = user(fx, "Treasurer", "TREASURER");
        treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        cfgMaker = user(fx, "Config Maker", "CONFIG_MAKER");
        cfgApprover = user(fx, "Config Approver", "CONFIG_APPROVER");
        rev = new RevTestSupport(ctx);
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (ArItBase.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            // Posting rules are global keys, so they are set up once, for any fund and category.
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '1R-ARIT'").query(Long.class).single() == 0) {
                rule(acct, "SALES", "RECEIVABLE", acct.account(controller, "1R-ARIT", "ASSET", null, true, true, "AGENT"));
                rule(acct, "SALES", "REVENUE", acct.account(controller, "4R-ARIT", "INCOME", null, true, false, null));
                rule(acct, "SALES", "ADVANCE", acct.account(controller, "2A-ARIT", "LIABILITY", null, true, false, null));
                rule(acct, "SALES", "DEDUCTION", acct.account(controller, "5D-ARIT", "EXPENSE", null, true, false, null));
                rule(acct, "REMITTANCE", "UNTRANSFERRED", acct.account(controller, "1T-ARIT", "ASSET", null, true, false, null));
                rule(acct, "REMITTANCE", "AGENT_CREDIT", acct.account(controller, "2C-ARIT", "LIABILITY", null, true, false, null));
                rule(acct, "AR_WRITE_OFF", "EXPENSE", acct.account(controller, "5W-ARIT", "EXPENSE", null, true, false, null));
                acct.account(controller, "1B-ARIT", "ASSET", null, true, false, null);
                rev.game(revAcct, GAME);
                new ConfigTestSupport(ctx).approved(cfgMaker, cfgApprover, "rev.allocation-rules", RULES, AccountingFixtures.EPOCH);
                new ConfigTestSupport(ctx).approved(cfgMaker, cfgApprover, "ar.writeoff-threshold", "1.00", AccountingFixtures.EPOCH);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        var org = new OrgFixtures(ctx);
        areaCode = "AA" + sfx;
        var area = org.typed(chief, areaCode, "AREA", null, AccountingFixtures.EPOCH);
        var region = org.typed(chief, "AR" + sfx, "REGION", area, AccountingFixtures.EPOCH);
        branchCode = "AB" + sfx;
        branch = org.typed(chief, branchCode, "BRANCH", region, AccountingFixtures.EPOCH);
        var cash = new CashFixtures(ctx);
        cash.bankAccount(treasuryOfficer, treasurer, "CO" + sfx, "Synthetic Bank", "71" + sfx, "OPERATING", branch, "1T-ARIT");
        cash.bankAccount(treasuryOfficer, treasurer, "CH" + sfx, "Synthetic Bank", "72" + sfx, "CHARITY", branch, "1B-ARIT");
        collecting = bank("CO" + sfx);
        charityAccount = bank("CH" + sfx);
    }

    void rule(AccountingFixtures acct, String event, String role, String account) {
        acct.rule(chief, controller, event, role, null, null, account);
    }

    static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    UUID bank(String code) {
        return jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    UUID agent(String code) {
        return Actors.as(arAcct, () -> agents.create(new AgentService.AgentInput(code, "Synthetic Agency " + code, branchCode, "individual",
                "SURETY", new BigDecimal("50000.00"), today.plusYears(1), null, today.plusYears(2), "Test address", "agent@example.test",
                "0917", null))).id();
    }

    ImportTestSupport.Job upload(long uploader, String type, String header, String rows) {
        var csv = header + "\n" + rows;
        return Actors.as(uploader, () -> ImportTestSupport.upload(ctx, type, type + sfx + "-" + rows.hashCode() + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
    }

    void uploadAndApprove(long uploader, String type, String approvalType, String header, String rows) {
        var job = upload(uploader, type, header, rows);
        assertThat(job.status()).as(() -> Actors.as(uploader, () -> ImportTestSupport.errors(ctx, job.id()))).isEqualTo("VALIDATED");
        Actors.as(uploader, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve(approvalType, job.id(), arSup);
    }

    static final String SALES = "business_date,draw_date,game_code,agency_code,gross_sales,deductions,net_due";
    static final String REMIT = "bank_account_code,remittance_date,bank_ref,agency_code,agency_name,branch_code,payment_mode,amount,sales_date_to";

    void sales(String rows) {
        uploadAndApprove(revAcct, "SALES", "IMPORT_SALES", SALES, rows);
    }

    void remit(String rows) {
        uploadAndApprove(arAcct, "REMITTANCE", "IMPORT_REMITTANCE", REMIT, rows);
    }

    /** GL balance (debit − credit) of an account in a fund at this test's branch. */
    BigDecimal gl(String code, String fund) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND b.fund_code = :f AND u.public_id = :u""")
                .param("c", code).param("f", fund).param("u", branch).query(BigDecimal.class).single();
    }

    RemittanceService.RemittanceView remittance(String bankRef) {
        return Actors.as(arAcct, () -> remittances.list(today, today)).stream().filter(r -> r.bankRef().equals(bankRef)).findFirst().orElseThrow();
    }

    /** Every GL balance at this test's branch equals the sum of its posted journal lines (a 299.85 was once stored as 300). */
    void assertBalancesMatchLines() {
        var mismatches = jdbc.sql("""
                SELECT COUNT(*) FROM (
                  SELECT b.account_id, b.fund_code, SUM(b.debit_total) d, SUM(b.credit_total) c FROM acct.gl_balance b
                  JOIN org.org_unit u ON u.id = b.org_unit_id WHERE u.public_id = :u GROUP BY b.account_id, b.fund_code) g
                FULL JOIN (
                  SELECT l.account_id, l.fund_code, SUM(l.debit) d, SUM(l.credit) c FROM acct.journal_line l
                  JOIN acct.journal j ON j.id = l.journal_id JOIN org.org_unit u ON u.id = l.org_unit_id
                  WHERE u.public_id = :u AND j.status = 'POSTED' GROUP BY l.account_id, l.fund_code) x
                ON x.account_id = g.account_id AND x.fund_code = g.fund_code
                WHERE COALESCE(g.d, 0) <> COALESCE(x.d, 0) OR COALESCE(g.c, 0) <> COALESCE(x.c, 0)""")
                .param("u", branch).query(Long.class).single();
        assertThat(mismatches).isZero();
    }
}
