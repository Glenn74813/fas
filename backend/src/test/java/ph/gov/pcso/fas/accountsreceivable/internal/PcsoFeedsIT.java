package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.integration.internal.IntegrationMapTestSupport;
import ph.gov.pcso.fas.integration.internal.PcsoFeedsTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * The connectors to PCSO's own systems (increment 100; TOR 9.1, 27.3.1, 27.3.2; CL-033, CL-034, CL-047) on SQL Server,
 * pulled from the built-in simulator through the same adapter a real endpoint would use: the lottery sales feed into
 * sales and prize uploads (receivables and the fund split after approval), the CSIS guarantee letters into disbursement
 * vouchers, the HRIS payroll into a journal upload; idempotency by the sender's record ID, the rejected queue (retry after
 * the master data is corrected, close with a reason), the control figures reconciled per run, the integration map, and
 * who may see and run the feeds. Outlets, hospitals, employees and amounts are synthetic.
 */
@Tag("TOR-9.1")
@Tag("TOR-27.3.1")
class PcsoFeedsIT extends ArItBase {

    long admin;
    long feedAccount;
    UUID feedAccountId;
    long supplierAdmin;
    long supplierApprover;
    long budgetOfficer;
    long budgetApprover;

    @BeforeEach
    void setUpFeeds() {
        var fx = new IdentityFixtures(ctx);
        admin = user(fx, "Integration Admin", "INTEGRATION_ADMIN");
        feedAccount = fx.user("Feed account " + sfx);
        for (var role : List.of("REVENUE_ACCOUNTANT", "ACCOUNTANT", "AP_CLERK")) {
            fx.activeGrant(feedAccount, role);
        }
        feedAccountId = fx.publicId(feedAccount);
        supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var acct = new AccountingFixtures(ctx);
        synchronized (ArItBase.class) {
            // the accounts the feeds post to by default (Revised Chart of Accounts codes)
            for (var a : List.of(new String[] {"50214120", "EXPENSE"}, new String[] {"50101010", "EXPENSE"}, new String[] {"50102010", "EXPENSE"},
                    new String[] {"20201010", "LIABILITY"}, new String[] {"20201020", "LIABILITY"}, new String[] {"20201030", "LIABILITY"},
                    new String[] {"20201040", "LIABILITY"}, new String[] {"20101020", "LIABILITY"}, new String[] {"10102020", "ASSET"})) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", a[0]).query(Long.class).single() == 0) {
                    acct.account(controller, a[0], a[1], null, true, false, null);
                }
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '2H-ARIT'").query(Long.class).single() == 0) {
                acct.account(controller, "2H-ARIT", "LIABILITY", null, true, true, "SUPPLIER");
            }
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'DISBURSEMENT_VOUCHER'").query(Long.class).single() == 0) {
                new ConfigTestSupport(ctx).series(cfgMaker, cfgApprover, "DISBURSEMENT_VOUCHER", "DISBURSEMENT_VOUCHER", "DISBURSEMENT_VOUCHER",
                        List.of("FUND"), "DV-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
            }
        }
    }

    @AfterEach
    void demoProfile() {
        PcsoFeedsTestSupport.profile(ctx, null, null, null, null, null, null);
    }

    private void profile(List<String> outlets, List<String> hospitals, List<String[]> employees) {
        PcsoFeedsTestSupport.profile(ctx, outlets, GAME, branchCode, hospitals, branchCode, employees);
    }

    private void configure(String feed, String format) {
        PcsoFeedsTestSupport.configure(ctx, admin, feed, feedAccountId, false, format, "Synthetic test of the connector");
    }

    /** The latest business date on or before {@code latest} whose epoch day leaves {@code rest} when divided by {@code by}. */
    private static LocalDate day(LocalDate latest, int by, int rest) {
        var d = latest;
        while (Math.floorMod(d.toEpochDay(), by) != rest) {
            d = d.minusDays(1);
        }
        return d;
    }

    @Test
    void theLotterySalesFeedPostsSalesAndPrizesOnceAndQueuesWhatItRejects() {
        var outlets = List.of("FA" + sfx, "FB" + sfx);
        outlets.forEach(this::agent);
        profile(outlets, List.of(), List.of());
        configure("LOTTERY", "JSON");
        assertThat(PcsoFeedsTestSupport.feed(ctx, admin, "LOTTERY").missingPermissions()).isEmpty();
        // an even day: both outlets' sales, an advance sale, an outlet the FAS does not have, two prizes
        var d = day(today.minusDays(3), 2, 0);
        var run = PcsoFeedsTestSupport.pull(ctx, admin, "LOTTERY", d, d).getFirst();
        assertThat(run.received()).isEqualTo(6);
        assertThat(run.posted()).isEqualTo(5);
        assertThat(run.rejected()).isEqualTo(1);
        assertThat(run.status()).isEqualTo("REJECTIONS");
        assertThat(run.reconciliation()).as(run.note()).isEqualTo("AGREES");
        assertThat(run.postedTotal().add(run.rejectedTotal())).isEqualByComparingTo(run.receivedTotal());

        var records = PcsoFeedsTestSupport.records(ctx, admin, "LOTTERY", null).stream().filter(r -> r.key().contains(d.toString().replace("-", ""))
                && (r.key().contains(sfx) || r.key().contains("AG-0199-" + GAME))).toList();
        var rejected = records.stream().filter(r -> "REJECTED".equals(r.status())).toList();
        assertThat(rejected).hasSize(1);
        assertThat(rejected.getFirst().errors()).as("the sales upload's own check names the outlet").contains("AG-0199");
        var sales = records.stream().filter(r -> "SALES".equals(r.type()) && "POSTED".equals(r.status())).toList();
        assertThat(sales).hasSize(3);
        assertThat(sales).allSatisfy(r -> assertThat(r.targetState()).isEqualTo("Waiting for approval"));
        // the bad row stays in the upload history with its reasons; the good rows went in a clean batch for approval
        var job = UUID.fromString(sales.getFirst().targetId());
        new WorkflowFixtures(ctx).approve("IMPORT_SALES", job, arSup);
        assertThat(PcsoFeedsTestSupport.records(ctx, admin, "LOTTERY", "POSTED").stream().filter(r -> r.id().equals(sales.getFirst().id())).findFirst()
                .orElseThrow().targetState()).isEqualTo("Approved and posted");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM rev.sales_line s JOIN ar.agent a ON a.id = s.agent_id WHERE a.agency_code = :a AND s.business_date = :d""")
                .param("a", outlets.getFirst()).param("d", d).query(Long.class).single()).as("the sale is recorded and allocated").isPositive();

        // pulled again: nothing is posted twice; only the rejected record is checked again
        var again = PcsoFeedsTestSupport.pull(ctx, admin, "LOTTERY", d, d).getFirst();
        assertThat(again.duplicates()).isEqualTo(5);
        assertThat(again.posted()).isZero();
        assertThat(again.rejected()).isEqualTo(1);
        assertThat(again.reconciliation()).isEqualTo("AGREES");

        // the rejected record is closed with a reason, by an administrator only
        assertThatThrownBy(() -> PcsoFeedsTestSupport.resolve(ctx, revAcct, rejected.getFirst().id(), "x")).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> PcsoFeedsTestSupport.resolve(ctx, admin, rejected.getFirst().id(), " ")).isInstanceOf(Errors.RuleViolation.class);
        PcsoFeedsTestSupport.resolve(ctx, admin, rejected.getFirst().id(), "Outlet closed before the draw; the platform reversed the sale (synthetic)");
        assertThat(PcsoFeedsTestSupport.records(ctx, admin, "LOTTERY", "RESOLVED")).extracting(PcsoFeedsTestSupport.Rec::id)
                .contains(rejected.getFirst().id());
    }

    @Test
    void csisGuaranteeLettersBecomeVouchersAndRejectedLettersAreRetriedOnceThePayeeIsOnFile() {
        var hospital = "HP" + sfx;
        var later = "HX" + sfx;
        new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, hospital, "Synthetic Hospital " + sfx, "4" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, "2H-ARIT");
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",CHARITY," + branchCode + ",50214120,5000000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "feed-budget-" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).as(() -> Actors.as(budgetOfficer, () -> ImportTestSupport.errors(ctx, job.id()))).isEqualTo("VALIDATED");
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        profile(List.of(), List.of(hospital, later), List.of());
        configure("CSIS", "CSV");
        // an even day not divisible by three, at least a week back: three letters (two to the hospital on file), one to an unknown hospital
        var d = day(today.minusDays(7), 6, 2);
        var run = PcsoFeedsTestSupport.pull(ctx, admin, "CSIS", d, d).getFirst();
        assertThat(run.received()).isEqualTo(4);
        assertThat(run.posted()).isEqualTo(2);
        assertThat(run.rejected()).isEqualTo(2);
        assertThat(run.reconciliation()).as(run.note()).isEqualTo("AGREES");
        var mine = PcsoFeedsTestSupport.records(ctx, admin, "CSIS", null).stream().filter(r -> r.key().startsWith("GL-" + d.toString().replace("-", ""))).toList();
        var posted = mine.stream().filter(r -> "POSTED".equals(r.status())).toList();
        assertThat(posted).hasSize(2).allSatisfy(r -> assertThat(r.targetKind()).isEqualTo("VOUCHER"));
        assertThat(posted.stream().map(PcsoFeedsTestSupport.Rec::targetId).distinct()).as("one voucher per payee").hasSize(1);
        var dv = UUID.fromString(posted.getFirst().targetId());
        assertThat(jdbc.sql("SELECT fund_code FROM ap.disbursement_voucher WHERE public_id = :id").param("id", dv).query(String.class).single())
                .isEqualTo("CHARITY");
        assertThat(jdbc.sql("SELECT gross_amount FROM ap.disbursement_voucher WHERE public_id = :id").param("id", dv).query(BigDecimal.class).single())
                .isEqualByComparingTo(posted.stream().map(PcsoFeedsTestSupport.Rec::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(mine.stream().filter(r -> "REJECTED".equals(r.status())).map(PcsoFeedsTestSupport.Rec::errors))
                .anySatisfy(e -> assertThat(e).contains(later).contains("supplier master"))
                .anySatisfy(e -> assertThat(e).contains("HOSP-0999"));

        // the hospital is added; the retry posts its letter and leaves the other in the queue
        new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, later, "Synthetic Hospital Two " + sfx, "5" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, "2H-ARIT");
        var ids = mine.stream().filter(r -> "REJECTED".equals(r.status())).map(PcsoFeedsTestSupport.Rec::id).toList();
        var retry = PcsoFeedsTestSupport.retry(ctx, admin, "CSIS", ids);
        assertThat(retry.posted()).isEqualTo(1);
        assertThat(retry.rejected()).isEqualTo(1);
        assertThat(retry.status()).isEqualTo("REJECTIONS");
        assertThatThrownBy(() -> PcsoFeedsTestSupport.retry(ctx, admin, "CSIS", List.of(posted.getFirst().id()))).isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void theHrisPayrollBecomesAJournalForApprovalAndTheEmployeeMasterIsCompared() {
        var d = lastPayroll(today.minusDays(1));
        if (d.getYear() != today.getYear()) {
            return; // the year of the last payroll is not open in this test database
        }
        var known = "HE" + sfx;
        Actors.as(arAcct, () -> ctx.getBean(EmployeeAdvanceService.class).saveEmployee(null, new EmployeeAdvanceService.EmployeeInput(known,
                "Synthetic Employee " + sfx, branch, "Clerk", null, null, true, null, "PLANTILLA")));
        profile(List.of(), List.of(), List.of(new String[] {known, "Synthetic Employee " + sfx, "Clerk"}, new String[] {"HN" + sfx, "Synthetic Hire", "Aide"}));
        configure("HRIS", "CSV");
        var run = PcsoFeedsTestSupport.pull(ctx, admin, "HRIS", d, d).getFirst();
        assertThat(run.reconciliation()).as(run.note()).isEqualTo("AGREES");
        var mine = PcsoFeedsTestSupport.records(ctx, admin, "HRIS", null).stream().filter(r -> r.key().endsWith(known) || r.key().endsWith("HN" + sfx)).toList();
        var payroll = mine.stream().filter(r -> "PAYROLL".equals(r.type())).toList();
        assertThat(payroll).hasSize(2);
        assertThat(payroll).as(payroll::toString).anySatisfy(r -> assertThat(r.status()).isEqualTo("POSTED"));
        assertThat(payroll.stream().filter(r -> "REJECTED".equals(r.status())).findFirst().orElseThrow().errors()).contains("netPay");
        var good = payroll.stream().filter(r -> "POSTED".equals(r.status())).findFirst().orElseThrow();
        assertThat(good.targetState()).isEqualTo("Waiting for approval");
        new WorkflowFixtures(ctx).approve("IMPORT_JOURNALS", UUID.fromString(good.targetId()), chief);
        assertThat(PcsoFeedsTestSupport.records(ctx, admin, "HRIS", "POSTED").stream().filter(r -> r.id().equals(good.id())).findFirst().orElseThrow()
                .targetState()).isEqualTo("Approved and posted");
        assertThat(gl("20201020", "OPERATING")).as("the GSIS share is owed").isNegative();
        mine.stream().filter(r -> "EMPLOYEE".equals(r.type())).forEach(r -> assertThat(r.status()).isEqualTo("RECORDED"));
    }

    @Test
    void theFeedsArePublishedScheduledAndGuarded() {
        var nobody = new IdentityFixtures(ctx).user("No Role " + sfx);
        assertThatThrownBy(() -> PcsoFeedsTestSupport.feed(ctx, nobody, "CSIS")).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> PcsoFeedsTestSupport.pull(ctx, chief, "CSIS", today.minusDays(1), today.minusDays(1))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> PcsoFeedsTestSupport.configure(ctx, admin, "CSIS", null, true, null, null)).isInstanceOf(Errors.RuleViolation.class);
        // an account without the posting permissions is flagged
        var weak = new IdentityFixtures(ctx).user("Weak account " + sfx);
        var flagged = PcsoFeedsTestSupport.configure(ctx, admin, "HRIS", new IdentityFixtures(ctx).publicId(weak), false, "CSV", "Synthetic test");
        assertThat(flagged.missingPermissions()).contains("acct:journal:create");
        configure("HRIS", "CSV");
        // the published example parses in both encodings
        assertThat(PcsoFeedsTestSupport.example(ctx, admin, "LOTTERY", today.minusDays(1), "JSON")).contains("\"records\"").contains("controlTotal");
        assertThat(PcsoFeedsTestSupport.example(ctx, admin, "HRIS", today.minusDays(1), "CSV")).startsWith("#messageId");
        // the scheduled pull takes only what is due: nothing while the feed is off, the missing business date once it is on
        profile(List.of("FS" + sfx), List.of(), List.of());
        agent("FS" + sfx);
        configure("LOTTERY", "JSON");
        jdbc.sql("UPDATE intg.pcso_feed SET last_business_date = :d, pull_time = '00:00' WHERE code = 'LOTTERY'").param("d", today.minusDays(2)).update();
        assertThat(PcsoFeedsTestSupport.pullDue(ctx)).isZero();
        PcsoFeedsTestSupport.configure(ctx, admin, "LOTTERY", feedAccountId, true, null, "Turn on the daily pull (synthetic)");
        jdbc.sql("UPDATE intg.pcso_feed SET enabled = 0 WHERE code <> 'LOTTERY'").update();
        assertThat(PcsoFeedsTestSupport.pullDue(ctx)).isEqualTo(1);
        assertThat(PcsoFeedsTestSupport.feed(ctx, admin, "LOTTERY").lastBusinessDate()).isEqualTo(today.minusDays(1));
        assertThat(PcsoFeedsTestSupport.pullDue(ctx)).isZero();
        PcsoFeedsTestSupport.configure(ctx, admin, "LOTTERY", feedAccountId, false, null, "Back to on demand (synthetic)");
        // the integration map shows the connector, simulated, with its activity
        var lottery = Actors.as(admin, () -> IntegrationMapTestSupport.map(ctx, false)).external().stream().filter(e -> e.code().equals("LOTTERY"))
                .findFirst().orElseThrow();
        assertThat(lottery.state()).isEqualTo("SIMULATED");
        assertThat(lottery.runs()).isPositive();
    }

    static LocalDate lastPayroll(LocalDate onOrBefore) {
        var monthEnd = onOrBefore.withDayOfMonth(onOrBefore.lengthOfMonth());
        if (onOrBefore.equals(monthEnd)) {
            return onOrBefore;
        }
        if (onOrBefore.getDayOfMonth() >= 15) {
            return onOrBefore.withDayOfMonth(15);
        }
        var prev = onOrBefore.minusMonths(1);
        return prev.withDayOfMonth(prev.lengthOfMonth());
    }
}
