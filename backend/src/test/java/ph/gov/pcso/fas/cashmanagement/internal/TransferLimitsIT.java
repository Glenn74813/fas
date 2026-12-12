package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Transfer limits and the transfer exception log (TOR 1.20) on SQL Server: limits per transfer and per day, the
 * accounts allowed to receive and the cut-off time, proposed and approved by different people with an effective date;
 * every refused transfer logged in its own transaction, filtered, exported and resolved with a note; the approval
 * bands by amount. Accounts and amounts are synthetic test data.
 */
@Tag("TOR-1.20")
class TransferLimitsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BankAccountService banks;
    @Autowired
    FundTransferService transfers;
    @Autowired
    TransferLimits limits;
    @Autowired
    JdbcClient jdbc;

    long treasuryOfficer, treasurer, controller, chief;
    String sfx;
    UUID unit;
    LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        treasuryOfficer = fx.user("Treasury Officer");
        treasurer = fx.user("Treasurer");
        controller = fx.user("Controller");
        chief = fx.user("Chief Accountant");
        fx.activeGrant(treasuryOfficer, "TREASURY_OFFICER");
        fx.activeGrant(treasurer, "TREASURER");
        fx.activeGrant(controller, "CONTROLLER");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        new AccountingFixtures(ctx).ensureConfig();
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "TL" + sfx, AccountingFixtures.EPOCH);
    }

    private BankAccountService.View openBank(String code) {
        var gl = new AccountingFixtures(ctx).account(controller, "1L" + code, "ASSET", null, true, false, null);
        var req = Actors.as(treasuryOfficer, () -> banks.requestOpen(new BankAccountService.Spec(code, "Synthetic Bank", "Test",
                "PCSO " + code, Integer.toString(Math.abs(code.hashCode())), "CURRENT", "OPERATING", unit, gl), "new account"));
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, req.id(), treasurer);
        return Actors.as(treasurer, () -> banks.list()).stream().filter(b -> b.code().equals(code)).findFirst().orElseThrow();
    }

    private TransferLimits.LimitView limit(UUID account, String perTxn, String daily, List<String> allowed, LocalTime cutoff) {
        var proposed = Actors.as(treasurer, () -> limits.propose(new TransferLimits.LimitInput("ACCOUNT", account, null,
                perTxn == null ? null : new BigDecimal(perTxn), daily == null ? null : new BigDecimal(daily), allowed, cutoff, today,
                "Treasury memo (synthetic)")));
        assertThat(proposed.status()).isEqualTo("PENDING_APPROVAL");
        new WorkflowFixtures(ctx).approve(TransferLimits.WORKFLOW, proposed.id(), controller);
        return proposed;
    }

    private FundTransferService.TransferView transfer(UUID from, UUID to, String amount, LocalDate date) {
        return Actors.as(treasuryOfficer, () -> transfers.request(new FundTransferService.TransferInput(from, to, new BigDecimal(amount), date, null,
                "Synthetic transfer")));
    }

    private String refusal(UUID from, UUID to, String amount, LocalDate date) {
        try {
            transfer(from, to, amount, date);
        } catch (DomainException e) {
            return e.code();
        }
        throw new AssertionError("The transfer of " + amount + " was not refused");
    }

    @Test
    void limitsAreApprovedEnforcedAndEveryRefusalIsLoggedForReview() {
        var a = openBank("TA" + sfx);
        var b = openBank("TB" + sfx);
        var c = openBank("TC" + sfx);

        // proposed by the treasurer, approved by someone else (the proposer cannot approve)
        var proposed = Actors.as(treasurer, () -> limits.propose(new TransferLimits.LimitInput("ACCOUNT", a.id(), null, new BigDecimal("1000.00"),
                new BigDecimal("1500.00"), List.of(b.code()), null, today, "Treasury memo (synthetic)")));
        assertThatThrownBy(() -> Actors.as(treasurer, () -> limits.propose(new TransferLimits.LimitInput("ACCOUNT", a.id(), null,
                new BigDecimal("5.00"), null, null, null, today, "again")))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(treasurer, () -> limits.propose(new TransferLimits.LimitInput("ACCOUNT", b.id(), null,
                new BigDecimal("500.00"), new BigDecimal("100.00"), null, null, today, "daily below per transfer"))))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(treasuryOfficer, () -> limits.propose(new TransferLimits.LimitInput("ACCOUNT", b.id(), null,
                new BigDecimal("500.00"), null, null, null, today, "not mine to set")))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(TransferLimits.WORKFLOW, proposed.id(), treasurer)).isInstanceOf(DomainException.class);
        // not in force until approved
        transfer(a.id(), c.id(), "5000.00", today.plusDays(2));
        new WorkflowFixtures(ctx).approve(TransferLimits.WORKFLOW, proposed.id(), controller);
        var approved = Actors.as(treasurer, () -> limits.limits()).limits().stream().filter(l -> l.id().equals(proposed.id())).findFirst().orElseThrow();
        assertThat(approved.status()).isEqualTo("APPROVED");
        assertThat(approved.inForce()).isTrue();
        assertThat(approved.decidedBy()).isEqualTo("Controller");
        assertThat(approved.proposedBy()).isEqualTo("Treasurer");
        assertThat(approved.decidedAt()).isNotNull();

        // enforced on request: per transfer, per day (pending ones count), the accounts allowed to receive
        assertThat(refusal(a.id(), b.id(), "1200.00", today)).isEqualTo("TRANSFER_OVER_TRANSACTION_LIMIT");
        assertThat(transfer(a.id(), b.id(), "900.00", today).status()).isEqualTo("PENDING_APPROVAL");
        assertThat(refusal(a.id(), b.id(), "700.00", today)).isEqualTo("TRANSFER_OVER_DAILY_LIMIT");
        assertThat(transfer(a.id(), b.id(), "700.00", today.plusDays(1)).status()).isEqualTo("PENDING_APPROVAL"); // another day
        assertThat(refusal(a.id(), c.id(), "100.00", today)).isEqualTo("TRANSFER_COUNTERPARTY_NOT_ALLOWED");
        // other refusals of a transfer request are logged too
        assertThat(refusal(a.id(), a.id(), "100.00", today)).isEqualTo("SAME_ACCOUNT");

        // the log survives the refused requests' rollback; filtered, exported and resolved with a note
        var log = Actors.as(controller, () -> limits.exceptions(new TransferLimits.Filter("OPEN", today, today, "FUND_TRANSFER", null, a.code())));
        assertThat(log.items()).extracting(TransferLimits.ExceptionView::ruleCode).containsExactlyInAnyOrder("TRANSFER_OVER_TRANSACTION_LIMIT",
                "TRANSFER_OVER_DAILY_LIMIT", "TRANSFER_COUNTERPARTY_NOT_ALLOWED", "SAME_ACCOUNT");
        var overLimit = log.items().stream().filter(x -> x.ruleCode().equals("TRANSFER_OVER_TRANSACTION_LIMIT")).findFirst().orElseThrow();
        assertThat(overLimit.amount()).isEqualByComparingTo("1200");
        assertThat(overLimit.user()).isEqualTo("Treasury Officer");
        assertThat(overLimit.toAccount()).isEqualTo(b.code());
        assertThat(Actors.as(controller, () -> limits.exceptions(new TransferLimits.Filter(null, null, null, null, "TRANSFER_OVER_DAILY_LIMIT", a.code())))
                .items()).hasSize(1);
        var csv = Actors.as(controller, () -> limits.csv(new TransferLimits.Filter(null, null, null, null, null, a.code())));
        assertThat(csv.lines().findFirst().orElseThrow()).startsWith("Occurred (UTC),Transfer,Rule broken");
        assertThat(csv).contains("TRANSFER_COUNTERPARTY_NOT_ALLOWED");
        var xlsx = Actors.as(controller, () -> limits.xlsx(new TransferLimits.Filter(null, null, null, null, null, a.code())));
        assertThat(new String(xlsx, 0, 2, StandardCharsets.US_ASCII)).isEqualTo("PK");
        assertThatThrownBy(() -> Actors.as(treasurer, () -> limits.resolve(overLimit.id(), " "))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(treasuryOfficer, () -> limits.resolve(overLimit.id(), "x"))).isInstanceOf(Errors.Forbidden.class);
        var resolved = Actors.as(treasurer, () -> limits.resolve(overLimit.id(), "Split into two approved transfers (synthetic)"));
        assertThat(resolved.resolved()).isTrue();
        assertThat(resolved.resolvedBy()).isEqualTo("Treasurer");
        assertThatThrownBy(() -> Actors.as(treasurer, () -> limits.resolve(overLimit.id(), "again"))).isInstanceOf(Errors.Conflict.class);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM cash.transfer_exception WHERE public_id = :id").param("id", overLimit.id()).query(Long.class).single())
                .isEqualTo(1);
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM cash.transfer_exception WHERE public_id = :id").param("id", overLimit.id()).update())
                .isInstanceOf(org.springframework.dao.DataAccessException.class);

        // a later approved limit replaces the earlier one: a cut-off time for transfers dated today
        var cutoff = limit(a.id(), null, null, null, LocalTime.MIDNIGHT);
        assertThat(refusal(a.id(), c.id(), "10.00", today)).isEqualTo("TRANSFER_AFTER_CUTOFF");
        assertThat(transfer(a.id(), c.id(), "10.00", today.plusDays(1)).status()).isEqualTo("PENDING_APPROVAL");
        var summary = Actors.as(controller, () -> limits.limits());
        assertThat(summary.limits()).filteredOn(l -> l.id().equals(cutoff.id())).singleElement().satisfies(l -> assertThat(l.inForce()).isTrue());
        assertThat(summary.limits()).filteredOn(l -> l.id().equals(proposed.id())).singleElement().satisfies(l -> assertThat(l.inForce()).isFalse());
        assertThat(summary.withoutLimit()).contains(b.code(), c.code()).doesNotContain(a.code());
    }

    /** Higher amounts need more approval levels: the amount bands (workflow_step.min_amount) of the transfer workflows. */
    @Test
    void transferWorkflowsHaveAmountBands() {
        for (var type : List.of(FundTransferService.WORKFLOW, "AR_REMITTANCE_TRANSFER")) {
            var bands = jdbc.sql("""
                    SELECT s.min_amount FROM wf.workflow_step s JOIN wf.workflow_version v ON v.id = s.version_id
                    JOIN wf.workflow_definition d ON d.id = v.definition_id
                    WHERE d.document_type = :t AND s.min_amount IS NOT NULL ORDER BY s.min_amount""").param("t", type).query(BigDecimal.class).list();
            assertThat(bands).as(type).isNotEmpty();
            assertThat(bands.get(0)).as(type).isPositive();
        }
    }
}
