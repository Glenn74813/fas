package ph.gov.pcso.fas.budget.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.budget.BudgetApi.Stage;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Budget control on SQL Server (TOR 21; G §6): approved budget upload, hard and soft control, overrides, stage
 * transfers, roll-up to summary accounts and parent units, amendments. Funds' control modes, amounts and accounts
 * are synthetic test data: the test sets CHARITY to HARD and PRIZE to SOFT; PCSO decides the real modes (CL-029).
 */
@Tag("MP-9-03")
@Tag("MP-9-05")
@Tag("MP-9-07")
@Tag("MP-9-09")
@Tag("MP-9-11")
class BudgetIT extends SqlServerIntegrationTest {

    private static final AtomicInteger YEARS = new AtomicInteger(2151);

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BudgetApi budgetApi;
    @Autowired
    BudgetService budget;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long officer, approver, accountant, chief;
    int year;
    String sfx, mooe, supplies, travel;
    UUID dept, division;
    LocalDate date;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        officer = fx.user("Budget Officer");
        approver = fx.user("Budget Approver");
        accountant = fx.user("Accountant");
        chief = fx.user("Chief Accountant");
        fx.activeGrant(officer, "BUDGET_OFFICER");
        fx.activeGrant(approver, "BUDGET_APPROVER");
        fx.activeGrant(accountant, "ACCOUNTANT");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        ensureControlModes(fx);

        var acct = new AccountingFixtures(ctx);
        year = YEARS.getAndIncrement();
        acct.year(chief, year);
        date = LocalDate.of(year, 3, 1);
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        mooe = acct.account(chief, "50-" + sfx, "EXPENSE", null, false, false, null);   // summary
        supplies = acct.account(chief, "50-" + sfx + "-1", "EXPENSE", mooe, true, false, null);
        travel = acct.account(chief, "50-" + sfx + "-2", "EXPENSE", mooe, true, false, null);
        dept = new OrgFixtures(ctx).unit(chief, "BD" + sfx, AccountingFixtures.EPOCH);
        division = new OrgFixtures(ctx).child(chief, "BV" + sfx, dept, AccountingFixtures.EPOCH);
    }

    private void ensureControlModes(IdentityFixtures fx) {
        synchronized (BudgetIT.class) {
            if (ctx.getBean(ConfigLookup.class).effective(BudgetControl.MODE_KEY, "CHARITY", AccountingFixtures.EPOCH).isPresent()) {
                return;
            }
            var maker = fx.user("Config Maker");
            var checker = fx.user("Config Approver");
            fx.activeGrant(maker, "CONFIG_MAKER");
            fx.activeGrant(checker, "CONFIG_APPROVER");
            var config = new ConfigTestSupport(ctx);
            config.approved(maker, checker, BudgetControl.MODE_KEY, "CHARITY", "HARD", AccountingFixtures.EPOCH);
            config.approved(maker, checker, BudgetControl.MODE_KEY, "PRIZE", "SOFT", AccountingFixtures.EPOCH);
        }
    }

    /** Loads the budget through the approved upload. */
    private void load(String... rows) {
        var csv = new StringBuilder("year,fund_code,org_unit_code,account_code,amount\n");
        for (var r : rows) {
            csv.append(year).append(',').append(r).append('\n');
        }
        var job = Actors.as(officer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "budget-" + sfx + ".csv",
                new ByteArrayInputStream(csv.toString().getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).as(() -> Actors.as(officer, () -> ImportTestSupport.errors(ctx, job.id()))).isEqualTo("VALIDATED");
        Actors.as(officer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), approver);
    }

    private BudgetApi.Result move(String fund, UUID unit, String account, Stage from, Stage to, String amount, String doc,
            String ack, UUID line) {
        return Actors.as(accountant, () -> tx.execute(s -> budgetApi.move(new BudgetApi.Movement("test", "TEST_PR", doc, "APPROVED",
                null, date, fund, unit, account, from, to, new BigDecimal(amount), ack, line))));
    }

    @Test
    void approvedUploadBecomesTheBudget() {
        load("CHARITY,BD" + sfx + "," + mooe + ",1000.00", "CHARITY,BD" + sfx + "," + travel + ",300.00");
        var lines = Actors.as(officer, () -> budget.utilization(year, "CHARITY", dept));
        assertThat(lines).hasSize(2).allSatisfy(l -> assertThat(l.controlMode()).isEqualTo("HARD"));
        assertThat(lines).extracting(BudgetApi.Availability::budget).usingElementComparator(BigDecimal::compareTo)
                .containsExactlyInAnyOrder(new BigDecimal("1000"), new BigDecimal("300"));
    }

    @Test
    void summaryAccountAndParentUnitCoverDetailCharges() {
        load("CHARITY,BD" + sfx + "," + mooe + ",1000.00", "CHARITY,BD" + sfx + "," + travel + ",300.00");
        // supplies has no line of its own: the MOOE line of the department covers the division's charge
        var a = budgetApi.availability("CHARITY", division, supplies, date);
        assertThat(a.budgetAccountCode()).isEqualTo(mooe);
        assertThat(a.orgUnitCode()).isEqualTo("BD" + sfx);
        // travel has its own line, which wins over the summary
        assertThat(budgetApi.availability("CHARITY", division, travel, date).budgetAccountCode()).isEqualTo(travel);
        assertThatThrownBy(() -> budgetApi.availability("OPERATING", division, travel, date))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "NO_BUDGET");
    }

    @Test
    void hardControlBlocksUnlessAnOverrideForThatDocumentIsApproved() {
        load("CHARITY,BD" + sfx + "," + mooe + ",100.00");
        var first = move("CHARITY", dept, supplies, null, Stage.PRE_COMMITMENT, "80", "PR-1-" + sfx, null, null);
        assertThat(first.after().available()).isEqualByComparingTo("20");
        assertThatThrownBy(() -> move("CHARITY", dept, supplies, null, Stage.PRE_COMMITMENT, "50", "PR-2-" + sfx, null, null))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "BUDGET_EXCEEDED");

        var overrideId = Actors.as(accountant, () -> budgetApi.requestOverride("TEST_PR", "PR-2-" + sfx, "CHARITY", dept, supplies,
                date, new BigDecimal("30"), "Urgent medical assistance"));
        // the requester cannot approve their own override
        new IdentityFixtures(ctx).activeGrant(accountant, "BUDGET_APPROVER");
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(BudgetControl.OVERRIDE_WORKFLOW, overrideId, accountant))
                .isInstanceOf(Errors.SodViolation.class);
        new WorkflowFixtures(ctx).approve(BudgetControl.OVERRIDE_WORKFLOW, overrideId, approver);

        // an override for one document does not help another
        assertThatThrownBy(() -> move("CHARITY", dept, supplies, null, Stage.PRE_COMMITMENT, "50", "PR-3-" + sfx, null, null))
                .isInstanceOf(Errors.RuleViolation.class);
        var over = move("CHARITY", dept, supplies, null, Stage.PRE_COMMITMENT, "50", "PR-2-" + sfx, null, null);
        assertThat(over.exceeded()).isTrue();
        assertThat(over.after().available()).isEqualByComparingTo("-30");
        assertThat(Actors.as(officer, () -> budget.overrides())).filteredOn(o -> o.id().equals(overrideId))
                .singleElement().satisfies(o -> assertThat(o.status()).isEqualTo("USED"));
    }

    @Test
    void softControlProceedsOnlyWithAnAcknowledgedReason() {
        load("PRIZE,BD" + sfx + "," + travel + ",100.00");
        assertThatThrownBy(() -> move("PRIZE", dept, travel, null, Stage.COMMITMENT, "150", "PO-1-" + sfx, null, null))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "BUDGET_WARNING");
        var r = move("PRIZE", dept, travel, null, Stage.COMMITMENT, "150", "PO-1-" + sfx, "Board-approved prize payout", null);
        assertThat(r.exceeded()).isTrue();
        assertThat(Actors.as(officer, () -> budget.ledger(r.after().budgetLineId()))).last()
                .satisfies(e -> assertThat(e.acknowledgement()).isEqualTo("Board-approved prize payout"));
    }

    @Test
    void stageTransfersMoveMoneyWithoutCountingItTwice() {
        load("CHARITY,BD" + sfx + "," + travel + ",500.00");
        var pr = move("CHARITY", dept, travel, null, Stage.PRE_COMMITMENT, "200", "PR-9-" + sfx, null, null);
        var line = pr.after().budgetLineId();
        var po = move("CHARITY", dept, travel, Stage.PRE_COMMITMENT, Stage.COMMITMENT, "200", "PO-9-" + sfx, null, line);
        assertThat(po.after().available()).isEqualByComparingTo("300");
        assertThat(po.after().preCommitment()).isEqualByComparingTo("0");
        assertThat(po.after().commitment()).isEqualByComparingTo("200");
        // the invoice came in lower: release the difference
        move("CHARITY", dept, travel, Stage.COMMITMENT, Stage.ACTUAL, "180", "INV-9-" + sfx, null, line);
        var released = move("CHARITY", dept, travel, Stage.COMMITMENT, null, "20", "INV-9-" + sfx, null, line);
        assertThat(released.after().available()).isEqualByComparingTo("320");
        assertThatThrownBy(() -> move("CHARITY", dept, travel, Stage.COMMITMENT, null, "1", "X-" + sfx, null, line))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "RELEASE_EXCEEDS_STAGE");
    }

    @Test
    void movementsAreIdempotent() {
        load("CHARITY,BD" + sfx + "," + travel + ",500.00");
        var m = new BudgetApi.Movement("test", "TEST_PR", "PR-I-" + sfx, "APPROVED", "pr:" + sfx, date, "CHARITY", dept, travel,
                null, Stage.PRE_COMMITMENT, new BigDecimal("100"), null, null);
        var a = Actors.as(accountant, () -> tx.execute(s -> budgetApi.move(m)));
        var b = Actors.as(accountant, () -> tx.execute(s -> budgetApi.move(m)));
        assertThat(b.alreadyApplied()).isTrue();
        assertThat(b.after().available()).isEqualByComparingTo(a.after().available()).isEqualByComparingTo("400");
    }

    @Test
    void amendmentsAreApprovedAndCannotCutBelowWhatIsConsumed() {
        load("CHARITY,BD" + sfx + "," + travel + ",500.00", "CHARITY,BD" + sfx + "," + supplies + ",100.00");
        move("CHARITY", dept, travel, null, Stage.COMMITMENT, "450", "PO-A-" + sfx, null, null);

        // realignment must net to zero within the fund
        assertThatThrownBy(() -> amend("REALIGNMENT", line(travel, "-100"), line(supplies, "50")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "INVALID_AMENDMENT");
        // can't take more than the 50 still available
        assertThatThrownBy(() -> amend("REALIGNMENT", line(travel, "-100"), line(supplies, "100")))
                .isInstanceOf(Errors.RuleViolation.class);

        var ok = amend("REALIGNMENT", line(travel, "-50"), line(supplies, "50"));
        new WorkflowFixtures(ctx).approve(BudgetService.AMENDMENT_WORKFLOW, ok.id(), approver);
        assertThat(budgetApi.availability("CHARITY", dept, travel, date).available()).isEqualByComparingTo("0");
        assertThat(budgetApi.availability("CHARITY", dept, supplies, date).budget()).isEqualByComparingTo("150");

        var supplemental = amend("SUPPLEMENTAL", line(travel, "1000"));
        new WorkflowFixtures(ctx).approve(BudgetService.AMENDMENT_WORKFLOW, supplemental.id(), approver);
        assertThat(budgetApi.availability("CHARITY", dept, travel, date).available()).isEqualByComparingTo("1000");
    }

    private BudgetService.AmendmentLineInput line(String account, String delta) {
        return new BudgetService.AmendmentLineInput("CHARITY", dept, account, new BigDecimal(delta));
    }

    private BudgetService.AmendmentView amend(String kind, BudgetService.AmendmentLineInput... lines) {
        return Actors.as(officer, () -> budget.requestAmendment(new BudgetService.AmendmentInput(year, kind, "BR-" + sfx,
                "test amendment", List.of(lines))));
    }
}
