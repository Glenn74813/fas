package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/** The account lists of the forms (MP 21-05): each field gets only the accounts that fit it; any signed-in user may ask. */
class AccountOptionsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    AccountOptionsController options;

    @Test
    void eachFieldGetsTheAccountsThatFitIt() {
        var fx = new IdentityFixtures(ctx);
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var clerk = fx.user("Anyone"); // no roles: codes and names are not sensitive
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var parent = acct.account(controller, "5AO" + sfx, "EXPENSE", null, false, false, null);
        var travel = acct.account(controller, "5AT" + sfx, "EXPENSE", parent, true, false, null);
        var payable = acct.account(controller, "2AP" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var cash = acct.account(controller, "1AC" + sfx, "ASSET", null, true, false, null);

        java.util.function.Function<List<AccountOptionsController.AccountOption>, List<String>> mine = l -> l.stream().map(AccountOptionsController.AccountOption::code)
                .filter(c -> c.endsWith(sfx)).toList();
        assertThat(mine.apply(Actors.as(clerk, () -> options.options(null, List.of("EXPENSE"), true, "EXCLUDE")))).containsExactly(travel);
        assertThat(mine.apply(Actors.as(clerk, () -> options.options(null, List.of("EXPENSE"), false, "ANY")))).containsExactly(parent, travel);
        assertThat(mine.apply(Actors.as(clerk, () -> options.options(null, null, true, "ONLY")))).containsExactly(payable);
        assertThat(mine.apply(Actors.as(clerk, () -> options.options(null, List.of("expense", "asset"), true, "EXCLUDE")))).containsExactly(cash, travel);
        assertThat(mine.apply(Actors.as(clerk, () -> options.options(null, null, true, "ANY")))).containsExactly(cash, payable, travel);
    }
}
