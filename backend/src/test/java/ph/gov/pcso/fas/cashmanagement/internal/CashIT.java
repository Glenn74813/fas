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
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Collections and deposits end to end (TOR 10.1.15, 10.2): bank account approval, order of payment, receipt by a
 * different person, deposit, cancellation, fund transfer. Accounts, natures, funds' rules and formats are synthetic.
 */
@Tag("TOR-10.2.1")
@Tag("TOR-10.2.6")
class CashIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BankAccountService banks;
    @Autowired
    CollectionService collections;
    @Autowired
    FundTransferService transfers;
    @Autowired
    JdbcClient jdbc;

    long collector, cashier, treasuryOfficer, treasurer, chief, controller;
    String sfx, bankGl, charityGl, nature;
    UUID unit;
    LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        collector = fx.user("Collecting Officer");
        cashier = fx.user("Cashier");
        treasuryOfficer = fx.user("Treasury Officer");
        treasurer = fx.user("Treasurer");
        chief = fx.user("Chief Accountant");
        controller = fx.user("Controller");
        fx.activeGrant(collector, "COLLECTING_OFFICER");
        fx.activeGrant(cashier, "CASHIER");
        fx.activeGrant(treasuryOfficer, "TREASURY_OFFICER");
        fx.activeGrant(treasurer, "TREASURER");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        ensureSeries(fx);
        var year = today.getYear();
        if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", year).query(Long.class).single() == 0) {
            acct.year(chief, year);
            acct.openYear(chief, year);
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "CS" + sfx, AccountingFixtures.EPOCH);
        bankGl = acct.account(controller, "1B" + sfx, "ASSET", null, true, false, null);
        charityGl = acct.account(controller, "1C" + sfx, "ASSET", null, true, false, null);
        // Rules are keyed globally, so the shared ones are set once; each test gets its own nature and revenue account.
        synchronized (CashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", UNDEPOSITED).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "COLLECTION", "UNDEPOSITED", "OPERATING", null,
                        acct.account(controller, UNDEPOSITED, "ASSET", null, true, false, null));
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", TRANSFER_OUT).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "FUND_TRANSFER", "TRANSFER_OUT", "OPERATING", null,
                        acct.account(controller, TRANSFER_OUT, "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "FUND_TRANSFER", "TRANSFER_IN", "CHARITY", null,
                        acct.account(controller, TRANSFER_IN, "INCOME", null, true, false, null));
            }
        }
        nature = "NAT_" + sfx;
        acct.rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature,
                acct.account(controller, "4R" + sfx, "INCOME", null, true, false, null));
    }

    static final String UNDEPOSITED = "1U-CASHIT";
    static final String TRANSFER_OUT = "9O-CASHIT";
    static final String TRANSFER_IN = "9I-CASHIT";

    private void ensureSeries(IdentityFixtures fx) {
        synchronized (CashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'CASH_RECEIPT'").query(Long.class).single() > 0) {
                return;
            }
            var maker = fx.user("Config Maker");
            var approver = fx.user("Config Approver");
            fx.activeGrant(maker, "CONFIG_MAKER");
            fx.activeGrant(approver, "CONFIG_APPROVER");
            var cfg = new ConfigTestSupport(ctx);
            cfg.series(maker, approver, CollectionService.OP_SERIES, "Orders of payment", "ORDER_OF_PAYMENT", "OP-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
            cfg.series(maker, approver, CollectionService.RECEIPT_SERIES, "Receipts", "CASH_RECEIPT", "AR-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
            cfg.series(maker, approver, CollectionService.DEPOSIT_SERIES, "Deposit slips", "DEPOSIT_SLIP", "DS-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
        }
    }

    private BankAccountService.View openBank(String code, String fund, String gl) {
        var req = Actors.as(treasuryOfficer, () -> banks.requestOpen(new BankAccountService.Spec(code, "Land Bank", "Diliman",
                "PCSO " + code, Integer.toString(Math.abs(code.hashCode())), "CURRENT", fund, unit, gl), "new account"));
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, req.id(), treasurer);
        return Actors.as(treasurer, () -> banks.list()).stream().filter(b -> b.code().equals(code)).findFirst().orElseThrow();
    }

    private CollectionService.OpView order(String amount) {
        return Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Juan dela Cruz",
                "Quezon City", null, null, List.of(new CollectionService.OpLineInput(nature, "Bid documents", new BigDecimal(amount))))));
    }

    private CollectionService.ReceiptView pay(CollectionService.OpView op, String cash, String check) {
        var payments = new java.util.ArrayList<CollectionService.PaymentInput>();
        if (cash != null) {
            payments.add(new CollectionService.PaymentInput("CASH", new BigDecimal(cash), null, null, null));
        }
        if (check != null) {
            payments.add(new CollectionService.PaymentInput("CHECK", new BigDecimal(check), "000123", "BPI", today));
        }
        return Actors.as(cashier, () -> collections.issueReceipt(op.opNo(), payments));
    }

    private BigDecimal glNet(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                WHERE a.code = :c""").param("c", code).query(BigDecimal.class).single();
    }

    @Test
    void collectDepositAndReport() {
        var bank = openBank("OPR" + sfx, "OPERATING", bankGl);
        var op = order("1500.00");
        assertThat(op.opNo()).startsWith("OP-");
        // the person who issued the order cannot collect it (SOD-03)
        new IdentityFixtures(ctx).activeGrant(collector, "CASHIER");
        assertThatThrownBy(() -> Actors.as(collector, () -> collections.issueReceipt(op.opNo(),
                List.of(new CollectionService.PaymentInput("CASH", new BigDecimal("1500.00"), null, null, null)))))
                .isInstanceOf(Errors.SodViolation.class);
        assertThatThrownBy(() -> pay(op, "1000.00", null)).isInstanceOf(Errors.RuleViolation.class); // short payment

        var receipt = pay(op, "1000.00", "500.00");
        assertThat(receipt.receiptNo()).startsWith("AR-");
        assertThat(receipt.cash()).isEqualByComparingTo("1000");
        assertThat(Actors.as(collector, () -> collections.order(op.opNo())).status()).isEqualTo("PAID");

        var undepositedBefore = glNet(UNDEPOSITED);
        var deposit = Actors.as(cashier, () -> collections.deposit(bank.id(), today, List.of(receipt.id())));
        assertThat(deposit.totalCash()).isEqualByComparingTo("1000");
        assertThat(deposit.totalCheck()).isEqualByComparingTo("500");
        assertThat(glNet(bankGl)).isEqualByComparingTo("1500");
        assertThat(undepositedBefore.subtract(glNet(UNDEPOSITED))).isEqualByComparingTo("1500");
        assertThat(glNet("4R" + sfx)).isEqualByComparingTo("-1500");
        // a deposited receipt cannot be deposited again or cancelled
        assertThatThrownBy(() -> Actors.as(cashier, () -> collections.deposit(bank.id(), today, List.of(receipt.id()))))
                .isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(cashier, () -> collections.requestCancel(receipt.id(), "error")))
                .isInstanceOf(Errors.RuleViolation.class);

        var register = Actors.as(cashier, () -> collections.register(today, today));
        assertThat(register.receipts()).extracting(CollectionService.ReceiptView::receiptNo).contains(receipt.receiptNo());
    }

    @Test
    void cancelledReceiptIsVoidedAndReversed() {
        var op = order("200.00");
        var receipt = pay(op, "200.00", null);
        var cancel = Actors.as(cashier, () -> collections.requestCancel(receipt.id(), "Wrong payor"));
        assertThat(cancel.status()).isEqualTo("CANCEL_PENDING");
        new WorkflowFixtures(ctx).approve(CollectionService.CANCEL_WORKFLOW, receipt.id(), treasurer);
        assertThat(Actors.as(cashier, () -> collections.receipt(receipt.id())).status()).isEqualTo("CANCELLED");
        assertThat(glNet("4R" + sfx)).isEqualByComparingTo("0");
        assertThat(jdbc.sql("SELECT status FROM cfg.number_allocation WHERE formatted = :n").param("n", receipt.receiptNo())
                .query(String.class).single()).isEqualTo("VOID");
        assertThat(Actors.as(collector, () -> collections.order(op.opNo())).status()).isEqualTo("OPEN"); // can be paid again
        assertThat(pay(op, "200.00", null).status()).isEqualTo("ISSUED");
    }

    /** RMC 98-2026: the cashier's receipt is an e-invoice: queued for the BIR in its format, and sent to the payor. */
    @Test
    void aReceiptIsQueuedForTheBirAndSentToThePayor() throws Exception {
        var op = Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Juan dela Cruz", "Quezon City",
                "123-456-789-00000", null, List.of(new CollectionService.OpLineInput(nature, "Bid documents", new BigDecimal("750.00"))), "juan" + sfx + "@example.test")));
        assertThat(op.payorEmail()).isEqualTo("juan" + sfx + "@example.test");
        assertThatThrownBy(() -> Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Juan dela Cruz", null, null, null,
                List.of(new CollectionService.OpLineInput(nature, "Bid documents", new BigDecimal("750.00"))), "not an address")))).isInstanceOf(Errors.RuleViolation.class);
        var issued = pay(op, "750.00", null);
        var receipt = Actors.as(cashier, () -> collections.receipt(issued.id()));
        assertThat(receipt.online()).isNotNull();
        assertThat(receipt.online().emailStatus()).isEqualTo("SENT");
        assertThat(receipt.online().email()).isEqualTo("juan" + sfx + "@example.test");
        assertThat(receipt.online().url()).contains("/e-invoice/");
        assertThat(receipt.online().birStatus()).isNotNull();
        // in the BIR's format: not listed in bill.cashier-tax-codes, so VAT-exempt
        var doc = new com.fasterxml.jackson.databind.ObjectMapper().readTree(jdbc.sql(
                "SELECT bir_json FROM bill.eis_submission WHERE doc_type = 'CASH_RCPT' AND doc_no = :n AND event = 'ISSUE'").param("n", receipt.receiptNo())
                .query(String.class).single()).get(0);
        assertThat(doc.path("CompInvoiceId").asText()).isEqualTo(receipt.receiptNo());
        assertThat(doc.path("DocType").asText()).isEqualTo("01");
        assertThat(doc.path("TransClass").asText()).isEqualTo("03");
        assertThat(doc.path("BuyerInfo").path("RegNm").asText()).isEqualTo("Juan dela Cruz");
        assertThat(doc.path("BuyerInfo").path("Tin").asText()).isEqualTo("123456789");
        assertThat(doc.path("NetAmtPay").decimalValue()).isEqualByComparingTo("750");
        // the BIR-format print of the receipt carries the link as a QR code
        var printed = Actors.as(cashier, () -> ctx.getBean(CashDocuments.class).data("CASH_RECEIPT_BIR", receipt.id().toString(), java.util.Map.of()));
        assertThat(printed).containsEntry("docNo", receipt.receiptNo()).containsEntry("vatExemptSales", "750.00").containsEntry("viewUrl", receipt.online().url());
        assertThat(String.valueOf(printed.get("qrImage"))).startsWith("data:image/png;base64,");
        // Increment 150: the receipt number as a Code 128 barcode, and the scan field finds the receipt for the cashier
        assertThat(String.valueOf(printed.get("barcodeImage"))).startsWith("data:image/png;base64,");
        assertThat(ph.gov.pcso.fas.accountspayable.internal.ApScanTestSupport.links(ctx, cashier, receipt.receiptNo()))
                .containsExactly("/cash?tab=receipts&date=" + receipt.receiptDate());
        // sent again to another address
        assertThat(Actors.as(cashier, () -> collections.send(receipt.id(), "other" + sfx + "@example.test")).online().email())
                .isEqualTo("other" + sfx + "@example.test");
        // cancelled: the BIR is told, and the payor's copy says so
        Actors.as(cashier, () -> collections.requestCancel(receipt.id(), "Wrong payor"));
        new WorkflowFixtures(ctx).approve(CollectionService.CANCEL_WORKFLOW, receipt.id(), treasurer);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM bill.eis_submission WHERE doc_type = 'CASH_RCPT' AND doc_no = :n AND event = 'CANCEL'")
                .param("n", receipt.receiptNo()).query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT cancelled FROM bill.e_delivery WHERE doc_no = :n").param("n", receipt.receiptNo()).query(Boolean.class).single()).isTrue();
    }

    @Test
    void bankAccountNumberIsRegisteredOnce() {
        var first = openBank("ONE" + sfx, "OPERATING", bankGl);
        assertThat(first.accountNumberMasked()).doesNotContain(Integer.toString(Math.abs(("ONE" + sfx).hashCode())));
        assertThatThrownBy(() -> Actors.as(treasuryOfficer, () -> banks.requestOpen(new BankAccountService.Spec("TWO" + sfx,
                "Land Bank", null, "Copy", Integer.toString(Math.abs(("ONE" + sfx).hashCode())), "CURRENT", "OPERATING", unit, bankGl),
                "duplicate"))).isInstanceOf(Errors.Conflict.class);
    }

    @Test
    void aBankAccountIsClosedOnlyWhenItHoldsNothing() {
        var bank = openBank("CLS" + sfx, "OPERATING", bankGl);
        var receipt = pay(order("75.00"), "75.00", null);
        Actors.as(cashier, () -> collections.deposit(bank.id(), today, List.of(receipt.id())));
        assertThatThrownBy(() -> Actors.as(treasuryOfficer, () -> banks.requestClose("CLS" + sfx, "Account no longer needed")))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "BANK_ACCOUNT_HAS_BALANCE");
        openBank("EMP" + sfx, "CHARITY", charityGl);
        assertThat(Actors.as(treasuryOfficer, () -> banks.requestClose("EMP" + sfx, "Account no longer needed")).status())
                .isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void depositOnlyToABankAccountOfTheSameFund() {
        var charity = openBank("CHR" + sfx, "CHARITY", charityGl);
        var receipt = pay(order("50.00"), "50.00", null);
        assertThatThrownBy(() -> Actors.as(cashier, () -> collections.deposit(charity.id(), today, List.of(receipt.id()))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "FUND_MISMATCH");
    }

    @Test
    void approvedTransferBetweenFundsKeepsEachFundBalanced() {
        var opr = openBank("OPX" + sfx, "OPERATING", bankGl);
        var chr = openBank("CHX" + sfx, "CHARITY", charityGl);
        var outBefore = glNet(TRANSFER_OUT);
        var inBefore = glNet(TRANSFER_IN);
        var t = Actors.as(treasuryOfficer, () -> transfers.request(new FundTransferService.TransferInput(opr.id(), chr.id(),
                new BigDecimal("300.00"), today, "TRF-1", "Charity share")));
        assertThat(glNet(charityGl)).isEqualByComparingTo("0");
        new WorkflowFixtures(ctx).approve(FundTransferService.WORKFLOW, t.id(), treasurer);
        assertThat(glNet(charityGl)).isEqualByComparingTo("300");
        assertThat(glNet(bankGl)).isEqualByComparingTo("-300");
        assertThat(glNet(TRANSFER_OUT).subtract(outBefore)).isEqualByComparingTo("300");
        assertThat(glNet(TRANSFER_IN).subtract(inBefore)).isEqualByComparingTo("-300");
        assertThat(Actors.as(treasurer, () -> transfers.list())).filteredOn(x -> x.id().equals(t.id()))
                .singleElement().satisfies(x -> assertThat(x.status()).isEqualTo("POSTED"));
    }
}
