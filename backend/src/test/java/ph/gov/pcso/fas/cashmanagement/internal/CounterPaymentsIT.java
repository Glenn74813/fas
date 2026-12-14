package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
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
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 102 (CL-021, CL-022): receipts numbered per cashier, and card and bank-transfer payments beside cash and
 * checks, as a COA auditor checks them: only the card's last four digits are kept, split tenders post each part to its
 * own account (undeposited collections, card payments to be settled, the bank credited), card and transfer receipts do
 * not go on a deposit slip, and the acquiring bank's settlement posts the net to the bank and its fee to bank charges.
 * Accounts and series are synthetic.
 */
@Tag("TOR-10.2.1")
@Tag("TOR-10.2.5")
class CounterPaymentsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BankAccountService banks;
    @Autowired
    CollectionService collections;
    @Autowired
    CardSettlements cards;
    @Autowired
    JdbcClient jdbc;

    long collector, cashier, otherCashier, treasuryOfficer, treasurer, chief, controller, maker, approver;
    String sfx, bankGl, nature, unitCode;
    UUID unit;
    LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        collector = fx.user("Counter Collecting Officer");
        cashier = fx.user("Counter Cashier");
        otherCashier = fx.user("Counter Other Cashier");
        treasuryOfficer = fx.user("Counter Treasury Officer");
        treasurer = fx.user("Counter Treasurer");
        chief = fx.user("Counter Chief Accountant");
        controller = fx.user("Counter Controller");
        maker = fx.user("Counter Config Maker");
        approver = fx.user("Counter Config Approver");
        fx.activeGrant(collector, "COLLECTING_OFFICER");
        fx.activeGrant(cashier, "CASHIER");
        fx.activeGrant(otherCashier, "CASHIER");
        fx.activeGrant(treasuryOfficer, "TREASURY_OFFICER");
        fx.activeGrant(treasurer, "TREASURER");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        fx.activeGrant(maker, "CONFIG_MAKER");
        fx.activeGrant(approver, "CONFIG_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var cfg = new ConfigTestSupport(ctx);
        synchronized (CashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'CASH_RECEIPT'").query(Long.class).single() == 0) {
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
            for (var r : List.of(new String[] {CollectionService.CARD_CLEARING, "10399CRD", "ASSET"}, new String[] {CollectionService.CARD_FEES, "50301CRD", "EXPENSE"})) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.posting_rule WHERE event_type = 'COLLECTION' AND account_role = :r AND (fund_code IS NULL OR fund_code = 'OPERATING')")
                        .param("r", r[0]).query(Long.class).single() == 0) {
                    acct.rule(chief, controller, "COLLECTION", r[0], "OPERATING", null, acct.account(controller, r[1], r[2], null, true, false, null));
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unitCode = "CP" + sfx;
        unit = new OrgFixtures(ctx).unit(chief, unitCode, AccountingFixtures.EPOCH);
        bankGl = acct.account(controller, "1P" + sfx, "ASSET", null, true, false, null);
        nature = "CPN_" + sfx;
        acct.rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature, acct.account(controller, "4P" + sfx, "INCOME", null, true, false, null));
        // this office's receipts: one series per cashier
        var series = "ARC_" + sfx;
        cfg.series(maker, approver, series, "Receipts per cashier " + sfx, "CASH_RECEIPT", List.of("ORG_UNIT", "CASHIER"),
                "R{ORG_UNIT}-{CASHIER}-{YYYY}-{SEQ:4}", AccountingFixtures.EPOCH);
        var upn = jdbc.sql("SELECT upn FROM iam.fas_user WHERE id = :id").param("id", cashier).query(String.class).single();
        cfg.approved(maker, approver, ReceiptNumbering.KEY, unit.toString(), "{\"series\":\"" + series + "\",\"cashierCodes\":{\"" + upn
                + "\":\"C01\"},\"basis\":\"each cashier's own series (synthetic)\"}", AccountingFixtures.EPOCH);
    }

    @Test
    void eachCashierHasASeriesAndSplitTendersPostEachPartToItsAccount() {
        var bank = openBank("CPB" + sfx);
        var a = Actors.as(cashier, () -> collections.issueReceipt(order("10000.00"), List.of(cash("4000.00"),
                CollectionService.PaymentInput.card(new BigDecimal("6000.00"), "VISA", "4242", "TID-01", "AP0001"))));
        var b = Actors.as(cashier, () -> collections.issueReceipt(order("3000.00"), List.of(
                CollectionService.PaymentInput.transfer(new BigDecimal("3000.00"), "Demo Bank (InstaPay)", "IP-" + sfx, today, bank))));
        var c = Actors.as(otherCashier, () -> collections.issueReceipt(order("500.00"), List.of(cash("500.00"))));

        // numbers: per cashier, each series from 1
        assertThat(a.receiptNo()).isEqualTo("R" + unitCode + "-C01-" + today.getYear() + "-0001");
        assertThat(b.receiptNo()).isEqualTo("R" + unitCode + "-C01-" + today.getYear() + "-0002");
        assertThat(c.receiptNo()).isEqualTo("R" + unitCode + "-" + ReceiptNumbering.defaultCode(otherCashier) + "-" + today.getYear() + "-0001");

        // the split: undeposited cash, card payments to be settled, and the bank the transfer credited
        assertThat(a.cash()).isEqualByComparingTo("4000.00");
        assertThat(a.card()).isEqualByComparingTo("6000.00");
        assertThat(lines(a.journalId())).containsExactlyInAnyOrder(CashIT.UNDEPOSITED + " D 4000.00", rule(CollectionService.CARD_CLEARING) + " D 6000.00",
                "4P" + sfx + " C 10000.00");
        assertThat(b.bankTransfer()).isEqualByComparingTo("3000.00");
        assertThat(lines(b.journalId())).containsExactlyInAnyOrder(bankGl + " D 3000.00", "4P" + sfx + " C 3000.00");
        assertThat(jdbc.sql("SELECT card_last4 FROM cash.receipt_payment p JOIN cash.receipt r ON r.id = p.receipt_id WHERE r.public_id = :r AND p.method = 'CARD'")
                .param("r", a.id()).query(String.class).single()).isEqualTo("4242");

        // a transfer is in the bank already: no deposit slip
        assertThatThrownBy(() -> Actors.as(cashier, () -> collections.deposit(bank, today, List.of(b.id())))).isInstanceOf(DomainException.class);

        // the acquiring bank settles the card payment net of its fee
        var settled = Actors.as(cashier, () -> cards.settle(new CardSettlements.SettleInput(bank, today, "ACQ-" + sfx, new BigDecimal("120.00"), List.of(a.id()))));
        assertThat(settled.grossAmount()).isEqualByComparingTo("6000.00");
        assertThat(settled.netAmount()).isEqualByComparingTo("5880.00");
        var journal = jdbc.sql("SELECT journal_id FROM cash.card_settlement WHERE acquirer_ref = :r").param("r", "ACQ-" + sfx).query(UUID.class).single();
        assertThat(lines(journal)).containsExactlyInAnyOrder(bankGl + " D 5880.00", rule(CollectionService.CARD_FEES) + " D 120.00",
                rule(CollectionService.CARD_CLEARING) + " C 6000.00");
        assertThat(Actors.as(cashier, () -> cards.payments(today, today, "OPERATING", true))).noneMatch(p -> p.receiptId().equals(a.id()));
        // settled once only; a settled card receipt is not cancelled
        assertThatThrownBy(() -> Actors.as(cashier, () -> cards.settle(new CardSettlements.SettleInput(bank, today, "ACQ2-" + sfx, BigDecimal.ZERO, List.of(a.id())))))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> Actors.as(cashier, () -> collections.requestCancel(a.id(), "wrong payor"))).isInstanceOf(DomainException.class);
    }

    @Test
    void theFullCardNumberIsNeverTaken() {
        var op = order("1000.00");
        assertThatThrownBy(() -> Actors.as(cashier, () -> collections.issueReceipt(op, List.of(
                CollectionService.PaymentInput.card(new BigDecimal("1000.00"), "VISA", "4111111111111111", "TID-01", "AP0002")))))
                .isInstanceOf(DomainException.class)
                .satisfies(e -> assertThat(((DomainException) e).violations()).anyMatch(v -> v.message().contains("last 4 digits")));
        assertThatThrownBy(() -> Actors.as(cashier, () -> collections.issueReceipt(op, List.of(
                CollectionService.PaymentInput.card(new BigDecimal("1000.00"), "VISA", "4242", null, null)))))
                .isInstanceOf(DomainException.class);
    }

    private String rule(String role) {
        return jdbc.sql("""
                SELECT TOP 1 account_code FROM acct.posting_rule WHERE event_type = 'COLLECTION' AND account_role = :r AND (fund_code IS NULL OR fund_code = 'OPERATING')
                  AND subtype IS NULL AND status = 'APPROVED' ORDER BY CASE WHEN fund_code IS NULL THEN 1 ELSE 0 END, effective_from DESC""").param("r", role)
                .query(String.class).single();
    }

    private List<String> lines(UUID journal) {
        return jdbc.sql("""
                SELECT a.code, l.debit, l.credit FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.public_id = :j ORDER BY l.line_no""").param("j", journal).query((rs, n) -> {
                    var d = rs.getBigDecimal(2);
                    return rs.getString(1) + (d != null && d.signum() > 0 ? " D " + d.setScale(2) : " C " + rs.getBigDecimal(3).setScale(2));
                }).list();
    }

    private UUID openBank(String code) {
        var req = Actors.as(treasuryOfficer, () -> banks.requestOpen(new BankAccountService.Spec(code, "Land Bank", "Diliman",
                "PCSO " + code, "0013" + Math.abs(code.hashCode()), "CURRENT", "OPERATING", unit, bankGl), "new account"));
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, req.id(), treasurer);
        return Actors.as(treasurer, () -> banks.list()).stream().filter(x -> x.code().equals(code)).findFirst().orElseThrow().id();
    }

    private String order(String amount) {
        return Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Juan Reyes " + sfx, "Pasig City",
                "123-456-789-00000", null, List.of(new CollectionService.OpLineInput(nature, "Charge", new BigDecimal(amount)))))).opNo();
    }

    private static CollectionService.PaymentInput cash(String amount) {
        return new CollectionService.PaymentInput("CASH", new BigDecimal(amount), null, null, null);
    }
}
