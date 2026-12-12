package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;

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
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * The cash records of TOR 10.1.14(11) and the breakdown of the transfers of collections of TOR 10.1.15: the Cash
 * Receipts Record of a cashier carries each receipt and deposit with the undeposited balance running, and a transfer
 * of collections from a collecting account to another fund's account is shown as that fund's, with its journal.
 * Accounts, natures and amounts are synthetic.
 */
@Tag("TOR-10.1.14")
@Tag("TOR-10.1.15")
class CashRecordsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BankAccountService banks;
    @Autowired
    CollectionService collections;
    @Autowired
    FundTransferService transfers;
    @Autowired
    CashRecords records;
    @Autowired
    CollectionTransferBreakdown breakdown;
    @Autowired
    JdbcClient jdbc;

    long collector, cashier, treasuryOfficer, treasurer, chief, controller;
    String sfx, bankGl, charityGl, nature;
    UUID unit;
    LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));

    @BeforeEach
    void setUp() {
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        var fx = new IdentityFixtures(ctx);
        collector = fx.user("Collecting Officer");
        cashier = fx.user("Records Cashier " + sfx);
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
        // the same shared series and rules as CashIT, set once under the same lock
        synchronized (CashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'CASH_RECEIPT'").query(Long.class).single() == 0) {
                var maker = fx.user("Config Maker");
                var approver = fx.user("Config Approver");
                fx.activeGrant(maker, "CONFIG_MAKER");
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
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", CashIT.TRANSFER_OUT).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "FUND_TRANSFER", "TRANSFER_OUT", "OPERATING", null,
                        acct.account(controller, CashIT.TRANSFER_OUT, "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "FUND_TRANSFER", "TRANSFER_IN", "CHARITY", null,
                        acct.account(controller, CashIT.TRANSFER_IN, "INCOME", null, true, false, null));
            }
        }
        unit = new OrgFixtures(ctx).unit(chief, "CR" + sfx, AccountingFixtures.EPOCH);
        bankGl = acct.account(controller, "1D" + sfx, "ASSET", null, true, false, null);
        charityGl = acct.account(controller, "1E" + sfx, "ASSET", null, true, false, null);
        nature = "NAR_" + sfx;
        acct.rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature, acct.account(controller, "4S" + sfx, "INCOME", null, true, false, null));
    }

    private BankAccountService.View openBank(String code, String fund, String gl) {
        var req = Actors.as(treasuryOfficer, () -> banks.requestOpen(new BankAccountService.Spec(code, "Land Bank", "Diliman",
                "PCSO " + code, Integer.toString(Math.abs(code.hashCode())), "CURRENT", fund, unit, gl), "new account"));
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, req.id(), treasurer);
        return Actors.as(treasurer, () -> banks.list()).stream().filter(b -> b.code().equals(code)).findFirst().orElseThrow();
    }

    private CollectionService.ReceiptView collect(String amount) {
        var op = Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Maria Santos " + sfx,
                "Quezon City", null, null, List.of(new CollectionService.OpLineInput(nature, "Bid documents", new BigDecimal(amount))))));
        return Actors.as(cashier, () -> collections.issueReceipt(op.opNo(),
                List.of(new CollectionService.PaymentInput("CASH", new BigDecimal(amount), null, null, null))));
    }

    @Test
    void cashReceiptsRecordRunsTheUndepositedBalanceAndTheBreakdownFollowsTheTransfer() {
        var opr = openBank("ORC" + sfx, "OPERATING", bankGl);
        var chr = openBank("CRC" + sfx, "CHARITY", charityGl);
        var first = collect("1200.00");
        var second = collect("800.00");
        Actors.as(cashier, () -> collections.deposit(opr.id(), today, List.of(first.id())));

        var cashierId = jdbc.sql("SELECT public_id FROM iam.fas_user WHERE id = :id").param("id", cashier).query(UUID.class).single();
        var rec = Actors.as(treasurer, () -> records.receiptsRecord(today, today, "OPERATING", cashierId, ReportingDimensions.By.ALL));
        assertThat(rec.officers()).singleElement().satisfies(o -> {
            assertThat(o.accountableOfficer()).isEqualTo("Records Cashier " + sfx);
            assertThat(o.collected()).isEqualByComparingTo("2000.00");
            assertThat(o.deposited()).isEqualByComparingTo("1200.00");
            assertThat(o.closing()).isEqualByComparingTo(o.opening().add(new BigDecimal("800.00")));
            assertThat(o.rows()).extracting(CashRecords.ReceiptsRow::kind).containsOnly("RECEIPT", "DEPOSIT").hasSize(3);
            assertThat(o.rows()).filteredOn(r -> r.reference().equals(second.receiptNo())).singleElement()
                    .satisfies(r -> assertThat(r.accountCodes()).isEqualTo("4S" + sfx));
            assertThat(o.rows().get(o.rows().size() - 1).undeposited()).isEqualByComparingTo(o.closing());
        });

        var t = Actors.as(treasuryOfficer, () -> transfers.request(new FundTransferService.TransferInput(opr.id(), chr.id(),
                new BigDecimal("450.00"), today, "TRF-CR" + sfx, "Charity share of the collections")));
        new WorkflowFixtures(ctx).approve(FundTransferService.WORKFLOW, t.id(), treasurer);
        var b = Actors.as(treasurer, () -> breakdown.breakdown(today, today, "ORC" + sfx, ReportingDimensions.By.ALL));
        assertThat(b.sources()).singleElement().satisfies(s -> {
            assertThat(s.otherCollected()).isEqualByComparingTo("1200.00");
            assertThat(s.transferred()).isEqualByComparingTo("450.00");
            assertThat(s.lines()).filteredOn(l -> l.fundCode().equals("CHARITY")).singleElement().satisfies(l -> {
                assertThat(l.collected()).isEqualByComparingTo("450.00");
                assertThat(l.transferred()).isEqualByComparingTo("450.00");
                assertThat(l.destinationAccounts()).contains("CRC" + sfx);
            });
            assertThat(s.lines()).filteredOn(l -> l.fundCode().equals("OPERATING")).singleElement()
                    .satisfies(l -> assertThat(l.remaining()).isEqualByComparingTo("750.00"));
        });
        assertThat(b.transfers()).singleElement().satisfies(x -> assertThat(x.journalNo()).isNotBlank());
    }
}
