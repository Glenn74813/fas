package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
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
import ph.gov.pcso.fas.identity.OrgScopeResolver;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;

/**
 * Branch-scoped access in cash management (Inc 164; TOR 1.6, 10.2.x, 27.2.10; F-security-model tests
 * SEC-XBRANCH-CASH-*): a Cebu cashier collects, sees and deposits Cebu's orders of payment and receipts only, into
 * Cebu's bank accounts; another branch's receipt or order of payment is not found; head office sees every office.
 */
@Tag("TOR-1.6")
@Tag("TOR-27.2.10")
class BranchCashScopeIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CollectionService collections;
    @Autowired
    BankAccountService banks;
    @Autowired
    OrgScopeResolver scopes;
    @Autowired
    JdbcClient jdbc;

    final String sfx = Long.toString(System.nanoTime() % 1_000_000);
    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    long headCollector, headCashier, cebuCollector, cebuCashier;
    UUID cebu, davao, cebuBank, davaoBank, cebuReceipt, davaoReceipt;
    String nature, davaoOrder;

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
        headCollector = fx.user("Head Office Collecting Officer");
        fx.activeGrant(headCollector, "COLLECTING_OFFICER");
        headCashier = fx.user("Head Office Cashier");
        fx.activeGrant(headCashier, "CASHIER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (CashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'CASH_RECEIPT'").query(Long.class).single() == 0) {
                var maker = fx.user("Config Maker");
                fx.activeGrant(maker, "CONFIG_MAKER");
                var approver = fx.user("Config Approver");
                fx.activeGrant(approver, "CONFIG_APPROVER");
                var cfg = new ConfigTestSupport(ctx);
                cfg.series(maker, approver, CollectionService.OP_SERIES, "Orders of payment", "ORDER_OF_PAYMENT", "OP-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
                cfg.series(maker, approver, CollectionService.RECEIPT_SERIES, "Receipts", "CASH_RECEIPT", "AR-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
                cfg.series(maker, approver, CollectionService.DEPOSIT_SERIES, "Deposit slips", "DEPOSIT_SLIP", "DS-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", CashIT.UNDEPOSITED).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "COLLECTION", "UNDEPOSITED", "OPERATING", null,
                        acct.account(controller, CashIT.UNDEPOSITED, "ASSET", null, true, false, null));
            }
        }
        nature = "NBS_" + sfx;
        acct.rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature, acct.account(controller, "4BS" + sfx, "INCOME", null, true, false, null));
        var org = new OrgFixtures(ctx);
        var ho = org.typed(chief, "QH" + sfx, "HEAD_OFFICE", null, AccountingFixtures.EPOCH);
        cebu = org.typed(chief, "QC" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        davao = org.typed(chief, "QD" + sfx, "BRANCH", ho, AccountingFixtures.EPOCH);
        var cash = new CashFixtures(ctx);
        cash.bankAccount(treasuryOfficer, treasurer, "QC" + sfx, "Synthetic Bank", "91" + sfx, "OPERATING", cebu,
                acct.account(controller, "1QC" + sfx, "ASSET", null, true, false, null));
        cash.bankAccount(treasuryOfficer, treasurer, "QD" + sfx, "Synthetic Bank", "92" + sfx, "OPERATING", davao,
                acct.account(controller, "1QD" + sfx, "ASSET", null, true, false, null));
        cebuBank = bank("QC" + sfx);
        davaoBank = bank("QD" + sfx);
        cebuReceipt = collect(cebu, "1000.00").id();
        var d = collect(davao, "700.00");
        davaoReceipt = d.id();
        davaoOrder = d.opNo();

        var cebuId = scopes.idOf(cebu).orElseThrow();
        cebuCollector = fx.user("Cebu Collecting Officer");
        fx.activeGrant(cebuCollector, "COLLECTING_OFFICER", cebuId, true);
        cebuCashier = fx.user("Cebu Cashier");
        fx.activeGrant(cebuCashier, "CASHIER", cebuId, true);
    }

    private UUID bank(String code) {
        return jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", code).query(UUID.class).single();
    }

    private CollectionService.OpView order(long collector, UUID unit, String amount) {
        return Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Synthetic payor", null, null,
                null, List.of(new CollectionService.OpLineInput(nature, null, new BigDecimal(amount))))));
    }

    private CollectionService.ReceiptView collect(UUID unit, String amount) {
        var op = order(headCollector, unit, amount);
        return Actors.as(headCashier, () -> collections.issueReceipt(op.opNo(),
                List.of(new CollectionService.PaymentInput("CASH", new BigDecimal(amount), null, null, null))));
    }

    /** SEC-XBRANCH-CASH-01: a branch cashier sees the branch's receipts only; another branch's receipt is not found. */
    @Test
    void aBranchCashierSeesTheBranchsReceiptsOnly() {
        assertThat(Actors.as(cebuCashier, () -> collections.receipt(cebuReceipt)).id()).isEqualTo(cebuReceipt);
        assertThatThrownBy(() -> Actors.as(cebuCashier, () -> collections.receipt(davaoReceipt))).isInstanceOf(Errors.NotFound.class);
        var undeposited = Actors.as(cebuCashier, () -> collections.undeposited("OPERATING")).stream().map(CollectionService.ReceiptView::id).toList();
        assertThat(undeposited).contains(cebuReceipt).doesNotContain(davaoReceipt);
        assertThat(Actors.as(headCashier, () -> collections.undeposited("OPERATING")).stream().map(CollectionService.ReceiptView::id).toList())
                .contains(cebuReceipt, davaoReceipt);
    }

    /** SEC-XBRANCH-CASH-02: orders of payment are the branch's own: issued, opened and collected for its offices only. */
    @Test
    void ordersOfPaymentAreTheBranchsOwn() {
        assertThat(order(cebuCollector, cebu, "50.00").orgUnitCode()).isEqualTo("QC" + sfx);
        assertThatThrownBy(() -> order(cebuCollector, davao, "50.00")).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(cebuCollector, () -> collections.order(davaoOrder))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(cebuCashier, () -> collections.issueReceipt(davaoOrder,
                List.of(new CollectionService.PaymentInput("CASH", new BigDecimal("700.00"), null, null, null))))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(cebuCollector, () -> collections.orders(null, today, today))).isNotEmpty()
                .noneMatch(o -> o.orgUnitCode().equals("QD" + sfx));
    }

    /** SEC-XBRANCH-CASH-03: bank accounts and deposits: the branch's own accounts only; no deposit into another branch's account. */
    @Test
    void depositsGoIntoTheBranchsOwnAccounts() {
        var listed = Actors.as(cebuCashier, () -> banks.list()).stream().map(BankAccountService.View::id).toList();
        assertThat(listed).contains(cebuBank).doesNotContain(davaoBank);
        assertThatThrownBy(() -> Actors.as(cebuCashier, () -> collections.deposit(davaoBank, today, List.of(cebuReceipt))))
                .isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(cebuCashier, () -> collections.deposit(cebuBank, today, List.of(davaoReceipt))))
                .isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(cebuCashier, () -> collections.deposit(cebuBank, today, List.of(cebuReceipt)))).isNotNull();
    }
}
