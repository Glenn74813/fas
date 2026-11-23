package ph.gov.pcso.fas.financialreporting.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Kind;
import ph.gov.pcso.fas.financialreporting.internal.StatementLayout.Line;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/** Approved statement layout run over posted data (TOR 6.1). The layout and accounts are synthetic. */
class StatementIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    StatementService statements;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;

    @Test
    void approvedLayoutProducesTheStatementAndFlagsUnmappedAccounts() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        var controller = fx.user("Controller");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        int year = 2191;
        acct.year(chief, year);
        acct.openYear(chief, year);
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var unit = new OrgFixtures(ctx).unit(chief, "FS" + sfx, AccountingFixtures.EPOCH);
        var rev = acct.account(controller, "4F" + sfx, "INCOME", null, false, false, null);
        var revDetail = acct.account(controller, "4F" + sfx + "-1", "INCOME", rev, true, false, null);
        var cash = acct.account(controller, "1F" + sfx, "ASSET", null, true, false, null);
        var date = LocalDate.of(year, 2, 10);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("cash", "TEST", "FS-" + sfx, "ISSUED",
                null, date, date, false, "sale", List.of(
                        new PostingApi.Line(cash, "OPERATING", unit, new BigDecimal("500"), null, null, null, null),
                        new PostingApi.Line(revDetail, "OPERATING", unit, null, new BigDecimal("500"), null, null, null))))));

        var code = "SFP" + sfx;
        var layout = List.of(new Line(10, "Revenue", Kind.ACCOUNTS, List.of(rev), null, true),
                new Line(20, "Total", Kind.TOTAL, null, List.of(10), false));
        var v = Actors.as(chief, () -> statements.propose(new StatementService.LayoutInput(code, "Synthetic performance",
                "ACTIVITY", LocalDate.of(year, 1, 1), layout, "test layout")));
        assertThatThrownBy(() -> Actors.as(chief, () -> statements.run(code, year, 2, null)))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "NO_LAYOUT");
        new WorkflowFixtures(ctx).approve(StatementService.WORKFLOW, v.id(), controller);

        var report = Actors.as(chief, () -> statements.run(code, year, 2, "OPERATING"));
        assertThat(report.lines().get(0).amount()).isEqualByComparingTo("500");
        assertThat(report.lines().get(1).amount()).isEqualByComparingTo("500");
        assertThat(report.unmappedAccounts()).contains(cash);
        // January has no activity yet
        assertThat(Actors.as(chief, () -> statements.run(code, year, 1, null)).lines().get(0).amount()).isEqualByComparingTo("0");
    }
}
