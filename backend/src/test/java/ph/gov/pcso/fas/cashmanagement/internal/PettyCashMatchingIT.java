package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.checkmanagement.internal.CheckTestSupport;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * TOR 17.1 and 17.2 on SQL Server: receipts recorded and matched to petty cash vouchers by their PCV number (vouchers
 * paid against receipts, advances liquidated with a refund or an overspend, duplicate receipts refused, matching by
 * number and per fund), and the fund's balance as of past dates and upon each replenishment (computation kept, cash
 * count and its difference, balance when the check is released). Banks, accounts and amounts are synthetic.
 */
class PettyCashMatchingIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PettyCashService pettyCash;
    @Autowired
    PettyCashMatching matching;
    @Autowired
    CashRecords records;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long chief, controller, preparer, sig1, sig2, disburser, treasurer, treasuryOfficer, custodian, clerk, budgetOfficer, budgetApprover,
            supplierAdmin, supplierApprover;
    String sfx, expense, supplies, apControl, bankGl, equity, pettyGl;
    UUID unit, bank, payee;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    CashTestSupport cash;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        preparer = user(fx, "Check Preparer", "CHECK_PREPARER");
        sig1 = user(fx, "Signatory One", "CHECK_SIGNATORY_1");
        sig2 = user(fx, "Signatory Two", "CHECK_SIGNATORY_2");
        disburser = user(fx, "Disbursing Officer", "DISBURSING_OFFICER");
        treasurer = user(fx, "Treasurer", "TREASURER");
        treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        custodian = user(fx, "Custodian", "PETTY_CASH_CUSTODIAN");
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (PettyCashMatchingIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            series(fx, "DISBURSEMENT_VOUCHER", List.of("FUND"), "DV-{FUND}-{YYYY}-{SEQ:5}");
            series(fx, "PETTY_CASH_VOUCHER", List.of("FUND"), "PCV-{FUND}-{YYYY}-{SEQ:5}");
            // PCSO's rules for advances and replenishment (a placeholder until PCSO decides; CL-115)
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE config_key = :k AND status = 'APPROVED'")
                    .param("k", PettyCashRules.LIQUIDATION_KEY).query(Long.class).single() == 0) {
                new ConfigTestSupport(ctx).approved(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"),
                        PettyCashRules.LIQUIDATION_KEY, "{\"advancesAllowed\":true,\"liquidateWithinDays\":5,\"replenishAtPercent\":25,\"countTolerance\":5.00}",
                        AccountingFixtures.EPOCH);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "PM" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5P" + sfx, "EXPENSE", null, true, false, null);
        supplies = acct.account(controller, "5S" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2P" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        bankGl = acct.account(controller, "1P" + sfx, "ASSET", null, true, false, null);
        equity = acct.account(controller, "3P" + sfx, "EQUITY", null, true, false, null);
        pettyGl = acct.account(controller, "1Q" + sfx, "ASSET", null, true, false, null);
        payee = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "PM" + sfx, "Custodian " + sfx,
                "5" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "PM" + sfx, "Synthetic Bank", "77" + sfx, "OPERATING", unit, bankGl);
        bank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", "PM" + sfx).query(UUID.class).single();
        new CheckTestSupport(ctx).booklet(preparer, bank, 1, 50, 6);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,PM" + sfx + "," + expense + ",100000.00\n"
                + today.getYear() + ",OPERATING,PM" + sfx + "," + supplies + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "pm" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        cash = new CashTestSupport(ctx);
        var a = new BigDecimal("50000.00");
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "F" + sfx, "IN", null, today,
                today, false, "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private void series(IdentityFixtures fx, String code, List<String> dims, String format) {
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            return;
        }
        new ConfigTestSupport(ctx).series(user(fx, "Config Maker", "CONFIG_MAKER"), user(fx, "Config Approver", "CONFIG_APPROVER"), code,
                code, code, dims, format, AccountingFixtures.EPOCH);
    }

    private void release(UUID dv) {
        new WorkflowFixtures(ctx).approve("AP_DV", dv, chief);
        var checks = new CheckTestSupport(ctx);
        var c = checks.prepare(preparer, dv, bank, today);
        checks.sign(sig1, c, 1);
        checks.sign(sig2, c, 2);
        checks.release(disburser, c, "Custodian");
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                WHERE a.code = :c""").param("c", code).query(BigDecimal.class).single();
    }

    private PettyCashService.ExpenseInput receipt(String type, String no, String supplier, String account, String amount) {
        return new PettyCashService.ExpenseInput(null, type, no, supplier, null, "Purchase " + no, account, new BigDecimal(amount));
    }

    private PettyCashService.VoucherView pcv(UUID fund, LocalDate date, String kind, String amount, List<PettyCashService.ExpenseInput> receipts) {
        return Actors.as(custodian, () -> pettyCash.issue(fund, new PettyCashService.IssueInput(date, kind, "Payee " + amount, "Purpose " + amount,
                expense, new BigDecimal(amount), null, null, null, receipts)));
    }

    private PettyCashService.Balance balance(UUID fund, LocalDate asOf) {
        return Actors.as(custodian, () -> pettyCash.balance(fund, asOf));
    }

    @Test
    void expensesAreRecordedAndMatchedToVouchersByTheirPcvNumber() {
        var fund = cash.pettyCashFund(treasurer, "PM" + sfx, unit, custodian, payee, pettyGl, "10000.00");

        // a voucher paid against two receipts, charged to two accounts
        var paid = pcv(fund, today, "EXPENSE", "1000.00", List.of(receipt("OFFICIAL_RECEIPT", "OR-" + sfx, "Hardware " + sfx, expense, "700.00"),
                receipt("SALES_INVOICE", "SI-" + sfx, "Stationer " + sfx, supplies, "300.00")));
        assertThat(paid.expenseTotal()).isEqualByComparingTo("1000");
        var found = Actors.as(custodian, () -> matching.byNumber(paid.pcvNo()));
        assertThat(found.match()).isEqualTo("MATCHED");
        assertThat(found.receipts()).extracting(PettyCashService.ExpenseView::receiptNo).containsExactly("OR-" + sfx, "SI-" + sfx);
        assertThat(found.receiptsTotal()).isEqualByComparingTo("1000");

        // receipts that do not add up to the voucher, and a receipt already matched to another voucher, are refused
        assertThatThrownBy(() -> pcv(fund, today, "EXPENSE", "500.00", List.of(receipt("OFFICIAL_RECEIPT", "OR2-" + sfx, "Shop", expense, "450.00"))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "PCV_RECEIPTS_DIFFER");
        assertThatThrownBy(() -> pcv(fund, today, "EXPENSE", "700.00", List.of(receipt("OFFICIAL_RECEIPT", "OR-" + sfx, "hardware " + sfx, expense, "700.00"))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "DUPLICATE_RECEIPT").hasMessageContaining(paid.pcvNo());
        assertThatThrownBy(() -> pcv(fund, today, "EXPENSE", "50.00", List.of(receipt("OFFICIAL_RECEIPT", null, "Shop", expense, "50.00"))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "RECEIPT_NO_REQUIRED");

        // an advance: open until liquidated, then its unspent cash comes back
        var advance = pcv(fund, today, "ADVANCE", "2000.00", null);
        assertThat(advance.expenseTotal()).isNull();
        assertThat(Actors.as(custodian, () -> matching.byNumber(advance.pcvNo())).match()).isEqualTo("OPEN_ADVANCE");
        assertThat(balance(fund, today).balance()).isEqualByComparingTo("7000");
        assertThat(balance(fund, today).advancesOut()).isEqualByComparingTo("2000");
        var preview = Actors.as(custodian, () -> pettyCash.replenishmentPreview(fund));
        assertThat(preview.vouchers()).extracting(PettyCashService.PreviewVoucher::pcvNo).containsExactly(paid.pcvNo());
        assertThat(preview.advancesNotLiquidated()).extracting(PettyCashService.PreviewVoucher::pcvNo).containsExactly(advance.pcvNo());
        assertThat(preview.balanceAfter()).isEqualByComparingTo("8000");

        assertThatThrownBy(() -> Actors.as(clerk, () -> pettyCash.liquidate(advance.id(), null, List.of(receipt("OFFICIAL_RECEIPT", "X", "S", expense, "1.00")))))
                .isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(custodian, () -> pettyCash.liquidate(paid.id(), null, List.of(receipt("OFFICIAL_RECEIPT", "X1", "S", expense, "1.00")))))
                .isInstanceOf(Errors.Conflict.class).hasFieldOrPropertyWithValue("code", "PCV_NOT_ADVANCE");
        // COA Circular 2017-001: a certification stands in for a receipt only up to 300.00
        assertThatThrownBy(() -> Actors.as(custodian, () -> pettyCash.liquidate(advance.id(), today, List.of(receipt("CERTIFICATION", null, "Fares", expense, "300.01")))))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "CERTIFICATION_LIMIT");
        var liquidated = Actors.as(custodian, () -> pettyCash.liquidate(advance.id(), today, List.of(
                receipt("OFFICIAL_RECEIPT", "ORA-" + sfx, "Caterer " + sfx, expense, "1500.00"),
                receipt("CERTIFICATION", null, "Jeepney fares", expense, "250.00"))));
        assertThat(liquidated.refundAmount()).isEqualByComparingTo("250");
        assertThat(liquidated.additionalAmount()).isEqualByComparingTo("0");
        assertThat(balance(fund, today).balance()).isEqualByComparingTo("7250");
        assertThatThrownBy(() -> Actors.as(custodian, () -> pettyCash.liquidate(advance.id(), today, List.of(receipt("OFFICIAL_RECEIPT", "Y", "S", expense, "1.00")))))
                .isInstanceOf(Errors.Conflict.class);

        // an advance overspent: the difference is paid out of the fund on liquidation
        var small = pcv(fund, today, "ADVANCE", "500.00", null);
        var over = Actors.as(custodian, () -> pettyCash.liquidate(small.id(), today, List.of(receipt("CASH_INVOICE", "CI-" + sfx, "Printer " + sfx, supplies, "650.00"))));
        assertThat(over.additionalAmount()).isEqualByComparingTo("150");
        assertThat(balance(fund, today).balance()).isEqualByComparingTo("6600");

        // replenishment: the count differs from the books by more than the tolerance, so it is explained
        assertThatThrownBy(() -> Actors.as(custodian, () -> pettyCash.replenish(fund, null, new BigDecimal("6590.00"), null)))
                .isInstanceOf(Errors.RuleViolation.class).hasFieldOrPropertyWithValue("code", "COUNT_VARIANCE");
        var dv = Actors.as(custodian, () -> pettyCash.replenish(fund, null, new BigDecimal("6590.00"), "Short by 10.00; custodian to refund"));
        var rep = Actors.as(custodian, () -> pettyCash.replenishments(fund)).get(0);
        assertThat(rep.balanceBefore()).isEqualByComparingTo("6600");
        assertThat(rep.amount()).isEqualByComparingTo("3400");
        assertThat(rep.balanceAfter()).isEqualByComparingTo("10000");
        assertThat(rep.countVariance()).isEqualByComparingTo("-10");
        assertThat(rep.status()).isEqualTo("PENDING");
        assertThat(Actors.as(custodian, () -> matching.byNumber(small.pcvNo())).match()).isEqualTo("IN_REPLENISHMENT");

        // the printed PCV lists the receipts matched to it and the liquidation (TOR 17.1)
        var print = Actors.as(custodian, () -> ctx.getBean(CashDocuments.class).data("PETTY_CASH_VOUCHER", advance.id().toString(), java.util.Map.of()));
        assertThat(print.get("kind")).isEqualTo("Cash advance");
        assertThat((List<?>) print.get("receipts")).hasSize(2);
        assertThat(print.get("hasRefund")).isEqualTo(true);
        assertThat(print.get("receiptsTotal").toString()).contains("1,750.00");

        // the replenishment charges the receipts' accounts and reimburses each voucher's receipts by its PCV number
        release(dv);
        assertThat(gl(expense)).isEqualByComparingTo("2450");
        assertThat(gl(supplies)).isEqualByComparingTo("950");
        var report = Actors.as(custodian, () -> matching.report(fund, today, today));
        assertThat(report.vouchers()).extracting(PettyCashMatching.PcvMatch::match).containsOnly("REPLENISHED");
        assertThat(report.vouchers()).allSatisfy(r -> assertThat(r.replenishedAmount()).isEqualByComparingTo(r.expenseTotal()));
        assertThat(report.receipts()).isEqualByComparingTo("3400");
        assertThat(report.refunds()).isEqualByComparingTo("250");
        assertThat(report.additional()).isEqualByComparingTo("150");
        assertThat(report.mismatches()).isZero();
        assertThat(balance(fund, today).balance()).isEqualByComparingTo("10000");
        var released = Actors.as(custodian, () -> pettyCash.replenishments(fund)).get(0);
        assertThat(released.status()).isEqualTo("RELEASED");
        assertThat(released.balanceReleased()).isEqualByComparingTo("10000");

        // the Petty Cash Fund Record shows the refund and the overspend and closes on the imprest
        var record = Actors.as(custodian, () -> records.pettyCashRecord("PM" + sfx, today, today));
        assertThat(record.rows()).extracting(CashRecords.PettyRow::kind).contains("REFUND", "REPLENISHMENT");
        assertThat(record.closing()).isEqualByComparingTo("10000");
    }

    @Test
    void theBalanceAsOfAPastDateIsAsItStoodThenAndUponEachReplenishment() {
        var fund = cash.pettyCashFund(treasurer, "PB" + sfx, unit, custodian, payee, pettyGl, "5000.00");
        pcv(fund, today.minusDays(10), "EXPENSE", "1000.00", null);
        var advance = pcv(fund, today.minusDays(10), "ADVANCE", "500.00", null);
        Actors.as(custodian, () -> pettyCash.liquidate(advance.id(), today.minusDays(3),
                List.of(receipt("OFFICIAL_RECEIPT", "ORB-" + sfx, "Supplier " + sfx, expense, "400.00"))));

        assertThat(balance(fund, today.minusDays(11)).balance()).isEqualByComparingTo("0"); // before the fund held cash
        assertThat(balance(fund, today.minusDays(10)).balance()).isEqualByComparingTo("3500");
        assertThat(balance(fund, today.minusDays(8)).balance()).isEqualByComparingTo("3500");
        assertThat(balance(fund, today.minusDays(8)).overdueAdvances()).isZero();
        assertThat(balance(fund, today.minusDays(4)).advancesOut()).isEqualByComparingTo("500");
        assertThat(balance(fund, today.minusDays(4)).overdueAdvances()).isEqualTo(1); // past the 5 days to liquidate
        assertThat(balance(fund, today.minusDays(3)).balance()).isEqualByComparingTo("3600");
        assertThat(balance(fund, today.minusDays(3)).awaitingReplenishment()).isEqualByComparingTo("1400");

        // a voucher cancelled today counted until today
        var cancelled = pcv(fund, today.minusDays(2), "EXPENSE", "2500.00", null);
        assertThat(balance(fund, today).balance()).isEqualByComparingTo("1100");
        assertThat(balance(fund, today).replenishmentDue()).isTrue(); // at or below 25% of the imprest
        Actors.as(custodian, () -> pettyCash.cancel(cancelled.id(), "Entered twice"));
        assertThat(balance(fund, today).balance()).isEqualByComparingTo("3600");
        assertThat(balance(fund, today.minusDays(1)).balance()).isEqualByComparingTo("1100");
        assertThat(balance(fund, today).replenishmentDue()).isFalse();

        var dv = Actors.as(custodian, () -> pettyCash.replenish(fund, null, new BigDecimal("3600.00"), null));
        assertThat(balance(fund, today).inReplenishment()).isEqualByComparingTo("1400");
        assertThat(balance(fund, today).balance()).isEqualByComparingTo("3600"); // until its check is released
        release(dv);
        var now = balance(fund, today);
        assertThat(now.balance()).isEqualByComparingTo("5000");
        assertThat(now.lastReplenishment().balanceBefore()).isEqualByComparingTo("3600");
        assertThat(now.lastReplenishment().amount()).isEqualByComparingTo("1400");
        assertThat(now.lastReplenishment().balanceAfter()).isEqualByComparingTo("5000");
        assertThat(now.lastReplenishment().countVariance()).isEqualByComparingTo("0");
        // the past is not rewritten by the replenishment
        assertThat(balance(fund, today.minusDays(1)).balance()).isEqualByComparingTo("1100");
        assertThat(balance(fund, today.minusDays(3)).balance()).isEqualByComparingTo("3600");
        assertThat(Actors.as(custodian, () -> pettyCash.funds()).stream().filter(f -> f.id().equals(fund)).findFirst().orElseThrow().balance())
                .isEqualByComparingTo("5000");
        // the Petty Cash Fund Record agrees with the balance as of each date
        var record = Actors.as(custodian, () -> records.pettyCashRecord("PB" + sfx, today.minusDays(3), today));
        assertThat(record.opening()).isEqualByComparingTo("3500");
        assertThat(record.closing()).isEqualByComparingTo("5000");
    }
}
