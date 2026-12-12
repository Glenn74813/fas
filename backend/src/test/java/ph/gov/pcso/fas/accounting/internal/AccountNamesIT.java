package ph.gov.pcso.fas.accounting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Account names in uploads (TOR 2.1.10): the Imports preview shows the account and office names beside the codes, and a
 * journal upload takes an account's exact name in place of its code when only one active account has it (a name two
 * accounts share is refused, asking for the code). Synthetic data.
 */
class AccountNamesIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PeriodService periods;
    @Autowired
    LedgerReports ledgers;

    @Test
    void journalUploadShowsNamesAndTakesAnAccountByItsName() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var accountant = fx.user("Accountant");
        fx.activeGrant(accountant, "ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        var year = DimensionReportsIT.YEAR;
        synchronized (DimensionReportsIT.class) {
            if (Actors.as(chief, () -> periods.list()).stream().noneMatch(y -> y.yearNo() == year)) {
                acct.year(chief, year);
                acct.openYear(chief, year);
            }
        }
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var office = "AN" + sfx;
        new OrgFixtures(ctx).unit(chief, office, AccountingFixtures.EPOCH);
        var cash = acct.account(controller, "1AN" + sfx, "ASSET", null, true, false, null);
        var income = acct.account(controller, "4AN" + sfx, "INCOME", null, true, false, null);
        var date = LocalDate.of(year, 3, 20).toString();
        var header = "journal_ref,posting_date,description,line_no,account_code,fund_code,org_unit_code,debit,credit\n";
        // the second line names the income account by its title, in another letter case
        var csv = header
                + "N1-" + sfx + "," + date + ",Upload by name (test),1," + cash + ",OPERATING," + office + ",75.00,\n"
                + "N1-" + sfx + "," + date + ",Upload by name (test),2," + (income + " TEST ACCOUNT").toLowerCase() + ",OPERATING," + office + ",,75.00\n";
        var job = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "names.csv", new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        assertThat(job.status()).isEqualTo("VALIDATED");
        var names = Actors.as(accountant, () -> ImportTestSupport.names(ctx, job.id()));
        assertThat(names.get(0)).containsEntry("account_code", cash + " test account").containsEntry("org_unit_code", office + " (test)");
        assertThat(names.get(1)).containsEntry("account_code", "Account " + income);
        Actors.as(accountant, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_JOURNALS", job.id(), chief);
        var gl = Actors.as(chief, () -> ledgers.generalLedger(income, LocalDate.of(year, 3, 1), LocalDate.of(year, 3, 31), "OPERATING", null));
        assertThat(gl.closing()).isEqualByComparingTo("-75.00");

        // a title two accounts share is not enough: the code is asked for
        var chart = ctx.getBean(ChartService.class);
        Actors.as(controller, () -> ctx.getBean(org.springframework.transaction.support.TransactionTemplate.class).execute(s -> chart.createUnchecked(
                new ChartService.AccountSpec("4AM" + sfx, "INCOME", income + " test account", null, false, true, false, null, true,
                        AccountingFixtures.EPOCH, "test fixture"), "COA_ACCOUNT_CREATED")));
        var ambiguous = header
                + "N2-" + sfx + "," + date + ",Ambiguous (test),1," + cash + ",OPERATING," + office + ",5.00,\n"
                + "N2-" + sfx + "," + date + ",Ambiguous (test),2," + income + " test account,OPERATING," + office + ",,5.00\n";
        var bad = Actors.as(accountant, () -> ImportTestSupport.upload(ctx, "JOURNALS", "ambiguous.csv",
                new ByteArrayInputStream(ambiguous.getBytes(StandardCharsets.UTF_8))));
        assertThat(bad.status()).isEqualTo("HAS_ERRORS");
        assertThat(Actors.as(accountant, () -> ImportTestSupport.errors(ctx, bad.id()))).contains("fits more than one account");
    }
}
