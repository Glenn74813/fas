package ph.gov.pcso.fas.bankreconciliation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;

/**
 * Branch-scoped access in bank reconciliation (Inc 164; TOR 1.6, 18.x, 27.2.10; F-security-model tests
 * SEC-XBRANCH-BREC-*): a Cebu reconciler reconciles the bank accounts of Cebu's offices only; another branch's account
 * is not found; head office reconciles every account. A bank account's office and fund place everything under it.
 */
@Tag("TOR-1.6")
@Tag("TOR-27.2.10")
class BranchReconScopeIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ReconService recon;
    @Autowired
    StatementSchedules schedules;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    JdbcClient jdbc;

    final String sfx = Long.toString(System.nanoTime() % 1_000_000);
    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    long headOffice, cebuReconciler;
    UUID cebuBank, davaoBank;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        var chief = fx.user("Chief Accountant");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        var controller = fx.user("Controller");
        fx.activeGrant(controller, "CONTROLLER");
        var treasuryOfficer = fx.user("Treasury Officer");
        fx.activeGrant(treasuryOfficer, "TREASURY_OFFICER");
        var treasurer = fx.user("Treasurer");
        fx.activeGrant(treasurer, "TREASURER");
        new AccountingFixtures(ctx).ensureConfig();
        var org = new OrgFixtures(ctx);
        var ho = org.typed(chief, "RH" + sfx, "HEAD_OFFICE", null, AccountingFixtures.EPOCH);
        var cebu = org.typed(chief, "RC" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        var davao = org.typed(chief, "RD" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        var acct = new AccountingFixtures(ctx);
        var cebuGl = acct.account(controller, "1RC" + sfx, "ASSET", null, true, false, null);
        var davaoGl = acct.account(controller, "1RD" + sfx, "ASSET", null, true, false, null);
        var cash = new CashFixtures(ctx);
        cash.bankAccount(treasuryOfficer, treasurer, "RC" + sfx, "Synthetic Bank", "81" + sfx, "OPERATING", cebu, cebuGl);
        cash.bankAccount(treasuryOfficer, treasurer, "RD" + sfx, "Synthetic Bank", "82" + sfx, "OPERATING", davao, davaoGl);
        cebuBank = bank("RC" + sfx);
        davaoBank = bank("RD" + sfx);

        headOffice = fx.user("Head Office Reconciler");
        fx.activeGrant(headOffice, "BANK_RECONCILER");
        cebuReconciler = fx.user("Cebu Bank Reconciler");
        fx.activeGrant(cebuReconciler, "BANK_RECONCILER", scopes.idOf(cebu).orElseThrow(), true);
    }

    private UUID bank(String code) {
        return jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    /** SEC-XBRANCH-BREC-01: the branch reconciles its own account; another branch's account is not found. */
    @Test
    void aBranchReconcilesItsOwnAccountsOnly() {
        assertThat(Actors.as(cebuReconciler, () -> recon.reconcile(cebuBank, today)).bankAccountCode()).isEqualTo("RC" + sfx);
        assertThat(Actors.as(cebuReconciler, () -> recon.lines(cebuBank, today, today, null))).isEmpty();
        assertThatThrownBy(() -> Actors.as(cebuReconciler, () -> recon.reconcile(davaoBank, today))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(cebuReconciler, () -> recon.history(davaoBank))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(cebuReconciler, () -> recon.adjustments(davaoBank))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(headOffice, () -> recon.reconcile(davaoBank, today)).bankAccountCode()).isEqualTo("RD" + sfx);
    }

    /** SEC-XBRANCH-BREC-02: statement schedules list the branch's accounts only; it cannot propose one for another branch. */
    @Test
    void statementSchedulesAreTheBranchsOwn() {
        Actors.as(headOffice, () -> schedules.propose(new StatementSchedules.ScheduleInput(davaoBank, "BANK_STATEMENT", "DAILY", null, null, 1,
                today, true, "Davao daily statement")));
        assertThat(Actors.as(cebuReconciler, () -> schedules.list(null))).noneMatch(s -> s.bankAccountId().equals(davaoBank));
        assertThat(Actors.as(headOffice, () -> schedules.list(null))).anyMatch(s -> s.bankAccountId().equals(davaoBank));
        assertThatThrownBy(() -> Actors.as(cebuReconciler, () -> schedules.list(davaoBank))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(cebuReconciler, () -> schedules.propose(new StatementSchedules.ScheduleInput(davaoBank, "BANK_STATEMENT",
                "DAILY", null, null, 1, today, true, "not mine"))))
                .isInstanceOf(Errors.NotFound.class);
    }
}
