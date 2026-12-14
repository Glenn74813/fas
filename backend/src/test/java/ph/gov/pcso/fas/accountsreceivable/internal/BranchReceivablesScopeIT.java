package ph.gov.pcso.fas.accountsreceivable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;

/**
 * Branch-scoped access in receivables and revenue allocation (Inc 165; TOR 1.6, 19.x, 27.2.10; F-security-model tests
 * SEC-XBRANCH-AR-*): a branch's AR and revenue accountants see its own agents and its own sales allocation only;
 * another branch's agent is not found; head office sees every branch. Agents, amounts and names are synthetic.
 */
@Tag("TOR-1.6")
@Tag("TOR-27.2.10")
class BranchReceivablesScopeIT extends ArItBase {

    @Autowired
    OrgScopeResolver scopes;

    /** SEC-XBRANCH-AR-01: agents and the sales allocation of a branch are its own. */
    @Test
    void aBranchSeesItsOwnAgentsAndSalesOnly() {
        var org = new OrgFixtures(ctx);
        var otherCode = "AO" + sfx;
        var area = org.typed(chief, "AQ" + sfx, "AREA", null, AccountingFixtures.EPOCH);
        var region = org.typed(chief, "AS" + sfx, "REGION", area, AccountingFixtures.EPOCH);
        org.typed(chief, otherCode, "BRANCH", region, AccountingFixtures.EPOCH);
        var mine = "AM" + sfx;
        var theirs = "AT" + sfx;
        var mineId = agent(mine);
        var theirsId = Actors.as(arAcct, () -> agents.create(new AgentService.AgentInput(theirs, "Synthetic Agency " + theirs, otherCode, "individual",
                "SURETY", new BigDecimal("50000.00"), today.plusYears(1), null, today.plusYears(2), "Test address", "agent@example.test",
                "0917", null))).id();
        var d = today.minusDays(1);
        sales(d + "," + d + "," + GAME + "," + mine + ",1000.00,,\n" + d + "," + d + "," + GAME + "," + theirs + ",3000.00,,\n");

        var fx = new IdentityFixtures(ctx);
        var unit = scopes.idOf(branch).orElseThrow();
        var branchAr = fx.user("Branch AR Accountant");
        fx.activeGrant(branchAr, "AR_ACCOUNTANT", unit, true);
        var branchRev = fx.user("Branch Revenue Accountant");
        fx.activeGrant(branchRev, "REVENUE_ACCOUNTANT", unit, true);

        assertThat(Actors.as(branchAr, () -> agents.list(null, null, null, sfx))).extracting(AgentService.AgentView::id)
                .contains(mineId).doesNotContain(theirsId);
        assertThat(Actors.as(arAcct, () -> agents.list(null, null, null, sfx))).extracting(AgentService.AgentView::id).contains(mineId, theirsId);
        assertThatThrownBy(() -> Actors.as(branchAr, () -> agents.get(theirsId))).isInstanceOf(Errors.NotFound.class);

        assertThat(rev.allocation(branchRev, d, d, "BRANCH").sourceGross()).isEqualByComparingTo("1000.00");
        assertThat(rev.allocation(revAcct, d, d, "BRANCH").sourceGross()).isGreaterThanOrEqualTo(new BigDecimal("4000.00"));
    }
}
