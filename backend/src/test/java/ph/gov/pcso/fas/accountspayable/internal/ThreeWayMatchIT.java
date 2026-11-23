package ph.gov.pcso.fas.accountspayable.internal;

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
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.budget.BudgetApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.inventory.internal.InvTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.procurement.PurchaseOrderApi;
import ph.gov.pcso.fas.procurement.internal.ProcTestSupport;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * The three-way match into vouchers (TOR 13.2–13.4, 22.4.9) on SQL Server: invoices matched with the PO and the
 * accepted deliveries, exceptions, the Department Manager's approval posting the AP clearing entry, the voucher from
 * the invoice, payment and cancellation, with GL and budget checked at each step so nothing is counted twice.
 * Suppliers, prices, accounts and tolerances are synthetic test data.
 */
@Tag("TOR-13.2")
@Tag("TOR-13.3")
@Tag("TOR-13.4")
@Tag("TOR-22.4.9")
class ThreeWayMatchIT extends SqlServerIntegrationTest {

    static final String SUSPENSE = "2N-INVIT";      // shared with InventoryIT (rules are global)
    static final String CLEARING = "2M-CLRIT";
    static final String VARIANCE = "5M-VARIT";
    static final String DISCOUNT = "4M-DISIT";
    static final String PENALTY = "4M-PENIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    InvoiceMatchService invoices;
    @Autowired
    VoucherService vouchers;
    @Autowired
    PurchaseOrderApi orders;
    @Autowired
    BudgetApi budget;
    @Autowired
    JdbcClient jdbc;

    long requisitioner, officer, approver, supply, inspector, clerk, manager, chief, controller, budgetOfficer, budgetApprover;
    String sfx, expense, apControl, pen, paper;
    UUID office, warehouse, supplier;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    ProcTestSupport proc;
    InvTestSupport inv;
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        requisitioner = user(fx, "Requisitioner", "REQUISITIONER");
        officer = user(fx, "Procurement Officer", "PROCUREMENT_OFFICER");
        approver = user(fx, "Procurement Approver", "PROCUREMENT_APPROVER");
        supply = user(fx, "Supply Officer", "SUPPLY_OFFICER");
        inspector = user(fx, "Inspection Officer", "INSPECTION_OFFICER");
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        manager = user(fx, "Department Manager", "AP_DEPARTMENT_MANAGER");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (ThreeWayMatchIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            onceForTheDatabase(fx, acct);
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        office = new OrgFixtures(ctx).unit(chief, "TM" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5T" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2T" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,TM" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "tm" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "TS" + sfx, "Matching Supplier " + sfx,
                "4" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        inv = new InvTestSupport(ctx);
        pen = "TPEN" + sfx;
        paper = "TPAP" + sfx;
        inv.category(supply, "TF" + sfx, "FIFO");
        inv.category(supply, "TW" + sfx, "WEIGHTED_AVERAGE");
        inv.item(supply, pen, "TF" + sfx, "box");
        inv.item(supply, paper, "TW" + sfx, "ream");
        warehouse = inv.warehouse(supply, "TWH" + sfx, office);
        proc = new ProcTestSupport(ctx);
        wf = new WorkflowFixtures(ctx);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    /** Rules, series and settings are global: set once per database (the IAR rules as InventoryIT sets them). */
    private void onceForTheDatabase(IdentityFixtures fx, AccountingFixtures acct) {
        var cfg = new ConfigTestSupport(ctx);
        var maker = user(fx, "Config Maker", "CONFIG_MAKER");
        var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '1N-INVIT'").query(Long.class).single() == 0) {
            acct.rule(chief, controller, "INVENTORY", "STOCK", null, null, acct.account(controller, "1N-INVIT", "ASSET", null, true, false, null));
            acct.rule(chief, controller, "INVENTORY", "EXPENSE", null, null, acct.account(controller, "5N-INVIT", "EXPENSE", null, true, false, null));
            acct.rule(chief, controller, "IAR", "SUSPENSE", null, null, acct.account(controller, SUSPENSE, "LIABILITY", null, true, false, null));
        }
        if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", CLEARING).query(Long.class).single() == 0) {
            acct.rule(chief, controller, "AP_MATCH", "CLEARING", null, null, acct.account(controller, CLEARING, "LIABILITY", null, true, false, null));
            acct.rule(chief, controller, "AP_MATCH", "PRICE_VARIANCE", null, null, acct.account(controller, VARIANCE, "EXPENSE", null, true, false, null));
            acct.rule(chief, controller, "AP_MATCH", "DISCOUNT", null, null, acct.account(controller, DISCOUNT, "INCOME", null, true, false, null));
            cfg.approved(maker, checker, InvoiceMatchService.TOLERANCE_KEY, "{\"priceAmount\":1.00,\"pricePercent\":5}", AccountingFixtures.EPOCH);
        }
        if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", PENALTY).query(Long.class).single() == 0) {
            acct.rule(chief, controller, "AP_VOUCHER", "PENALTY", null, null, acct.account(controller, PENALTY, "INCOME", null, true, false, null));
            // one tenth of one percent a day after two days' grace, at most ten percent of the PO (synthetic test rule)
            cfg.approved(maker, checker, DeliveryPenaltyService.RULE_KEY, "{\"ratePerDay\":0.001,\"graceDays\":2,\"maxRatio\":0.10}", AccountingFixtures.EPOCH);
        }
        for (var s : List.of("PURCHASE_REQUEST", "PURCHASE_ORDER", "IAR", "DISBURSEMENT_VOUCHER", "PURCHASE_RETURN")) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                cfg.series(maker, checker, s, s, s, List.of("FUND"), s.replace("PURCHASE_REQUEST", "PR").replace("PURCHASE_ORDER", "PO")
                        .replace("DISBURSEMENT_VOUCHER", "DV").replace("PURCHASE_RETURN", "RTS") + "-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
            }
        }
    }

    private UUID po(List<ProcTestSupport.Item> items, List<String> prices) {
        return proc.approvedPo(requisitioner, officer, approver, "OPERATING", office, items, supplier, prices, today.plusDays(10));
    }

    private ProcTestSupport.Item item(String code, String qty, String estimate) {
        return new ProcTestSupport.Item(office, expense, code, code == null ? "Repair service" : "Item " + code, code == null ? "lot" : "unit", qty, estimate);
    }

    private long line(UUID poId, int lineNo) {
        return orders.find(poId).orElseThrow().lines().stream().filter(l -> l.lineNo() == lineNo).findFirst().orElseThrow().id();
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND u.public_id = :u""").param("c", code).param("u", office)
                .query(BigDecimal.class).single();
    }

    private BudgetApi.Availability budget() {
        return budget.availability("OPERATING", office, expense, today);
    }

    private InvoiceMatchService.InvoiceInput invoice(UUID poId, String no, String stated, InvoiceMatchService.LineInput... lines) {
        return new InvoiceMatchService.InvoiceInput(poId, no, today, today, new BigDecimal(stated), null, List.of(lines));
    }

    private static InvoiceMatchService.LineInput l(long poLineId, String qty, String price) {
        return new InvoiceMatchService.LineInput(poLineId, new BigDecimal(qty), new BigDecimal(price), null);
    }

    private InvoiceMatchService.InvoiceView approvedInvoice(InvoiceMatchService.InvoiceInput in) {
        var draft = Actors.as(clerk, () -> invoices.create(in));
        assertThat(draft.matchStatus()).as(draft.exceptions().toString()).isEqualTo("MATCHED");
        Actors.as(clerk, () -> invoices.submit(draft.id(), null));
        wf.approve(InvoiceMatchService.WORKFLOW, draft.id(), manager);
        return Actors.as(clerk, () -> invoices.get(draft.id()));
    }

    @Test
    void invoicesAreMatchedClearedVoucheredAndPaidWithoutChargingTheBudgetTwice() {
        var po = po(List.of(item(pen, "100", "10.00"), item(null, "1", "500.00")), List.of("10.00", "500.00"));
        var dr1 = "TDR1-" + sfx;
        var iar1 = inv.acceptedIar(supply, inspector, po, warehouse, today, dr1, List.of(new InvTestSupport.Delivered(line(po, 1), "60", null),
                new InvTestSupport.Delivered(line(po, 2), "1", null)));
        inv.acceptedIar(supply, inspector, po, warehouse, today, "TDR2-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "40", null)));
        assertThat(gl(SUSPENSE)).isEqualByComparingTo("-1500.00");
        assertThat(budget().actual()).isEqualByComparingTo("1500.00");

        // TOR 13.2: the PO's lines are retrieved with what was accepted and is still to invoice
        var open = Actors.as(clerk, () -> invoices.openOrder(po));
        assertThat(open.openAmount()).isEqualByComparingTo("1500.00");
        assertThat(open.lines().get(0).open()).isEqualByComparingTo("100");
        assertThat(Actors.as(clerk, () -> invoices.invoiceable())).extracting(InvoiceMatchService.OpenOrder::poId).contains(po);

        // invoice A: 70 pens (60 from the first delivery, 10 from the second) and the service
        var a = approvedInvoice(invoice(po, "TINV-A" + sfx, "1200.00", l(line(po, 1), "70", "10.00"), l(line(po, 2), "1", "500.00")));
        assertThat(a.status()).isEqualTo("APPROVED");
        assertThat(a.totalAmount()).isEqualByComparingTo("1200.00");
        assertThat(a.lines().get(0).receipts()).hasSize(2);
        assertThat(a.lines().get(0).receipts().get(0).iarNo()).isEqualTo(iar1);
        assertThat(a.lines().get(0).receipts().get(1).quantity()).isEqualByComparingTo("10");
        assertThat(gl(SUSPENSE)).isEqualByComparingTo("-300.00");   // 1,200 of the 1,500 received is now invoiced
        assertThat(gl(CLEARING)).isEqualByComparingTo("-1200.00");
        assertThat(budget().actual()).isEqualByComparingTo("1500.00"); // the match does not touch the budget

        // the same supplier invoice cannot be entered twice
        assertThatThrownBy(() -> Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-A" + sfx, "100.00", l(line(po, 1), "10", "10.00")))))
                .isInstanceOf(Errors.Conflict.class);

        // the exception report shows what was received and not invoiced (30 pens of the second delivery)
        var report = Actors.as(clerk, () -> invoices.exceptions(today));
        var uninvoiced = report.receivedNotInvoiced().stream().filter(r -> r.poNo().equals(a.poNo())).toList();
        assertThat(uninvoiced).hasSize(1);
        assertThat(uninvoiced.get(0).quantity()).isEqualByComparingTo("30");
        assertThat(uninvoiced.get(0).amount()).isEqualByComparingTo("300.00");

        // invoice B: 31 pens is more than is left; corrected to 30 it matches
        var b = Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-B" + sfx, "310.00", l(line(po, 1), "31", "10.00"))));
        assertThat(b.matchStatus()).isEqualTo("EXCEPTION");
        assertThat(b.exceptions()).extracting(InvoiceMatchService.ExceptionView::code).containsExactly("QTY_NOT_RECEIVED");
        assertThat(Actors.as(clerk, () -> invoices.exceptions(today)).unmatchedInvoices()).extracting(InvoiceMatchService.ExceptionRow::invoiceId)
                .contains(b.id());
        assertThatThrownBy(() -> Actors.as(clerk, () -> invoices.submit(b.id(), null))).isInstanceOf(Errors.RuleViolation.class);
        var fixed = Actors.as(clerk, () -> invoices.update(b.id(), invoice(po, "TINV-B" + sfx, "300.00", l(line(po, 1), "30", "10.00"))));
        assertThat(fixed.matchStatus()).isEqualTo("MATCHED");
        Actors.as(clerk, () -> invoices.submit(b.id(), null));
        wf.approve(InvoiceMatchService.WORKFLOW, b.id(), manager);
        assertThat(gl(SUSPENSE)).isEqualByComparingTo("0");
        assertThat(Actors.as(clerk, () -> invoices.openOrder(po)).openAmount()).isEqualByComparingTo("0");

        // TOR 13.4: the voucher from invoice A clears AP clearing; the budget stays at actual until paid
        var va = Actors.as(clerk, () -> invoices.prepareVoucher(a.id(), today, null));
        assertThat(va.status()).isEqualTo("VOUCHERED");
        var dvA = va.dvId();
        var preview = Actors.as(clerk, () -> vouchers.preview(dvA));
        assertThat(preview.budget()).extracting(VoucherService.BudgetCheck::controlMode).containsOnly(VoucherService.CHARGED_AT_RECEIPT);
        assertThatThrownBy(() -> Actors.as(clerk, () -> vouchers.update(dvA, null))).isInstanceOf(Errors.Conflict.class);
        wf.approve(VoucherService.WORKFLOW, dvA, chief);
        var dv = Actors.as(clerk, () -> vouchers.get(dvA));
        assertThat(dv.status()).isEqualTo("APPROVED");
        assertThat(dv.invoiceId()).isEqualTo(a.id());
        assertThat(dv.billings()).extracting(VoucherService.BillingInput::invoiceNo).containsExactly("TINV-A" + sfx);
        assertThat(gl(CLEARING)).isEqualByComparingTo("-300.00");   // only invoice B remains in clearing
        assertThat(gl(apControl)).isEqualByComparingTo("-1200.00");
        assertThat(gl(expense)).isEqualByComparingTo("500.00");     // the service, charged once at acceptance
        assertThat(budget().actual()).isEqualByComparingTo("1500.00");

        Actors.as(clerk, () -> vouchers.released(dvA, today, "CHK-T" + sfx));
        assertThat(Actors.as(clerk, () -> invoices.get(a.id())).status()).isEqualTo("PAID");
        assertThat(budget().actual()).isEqualByComparingTo("300.00");
        assertThat(budget().disbursed()).isEqualByComparingTo("1200.00");

        // invoice B's voucher is cancelled after approval: the invoice can be vouchered again; the budget stays at actual
        var dvB = Actors.as(clerk, () -> invoices.prepareVoucher(b.id(), today, "Payment of pens " + sfx)).dvId();
        wf.approve(VoucherService.WORKFLOW, dvB, chief);
        assertThat(gl(CLEARING)).isEqualByComparingTo("0");
        Actors.as(clerk, () -> vouchers.requestCancel(dvB, "Wrong payee bank details"));
        wf.approve(VoucherService.CANCEL_WORKFLOW, dvB, chief);
        assertThat(Actors.as(clerk, () -> invoices.get(b.id())).status()).isEqualTo("APPROVED");
        assertThat(gl(CLEARING)).isEqualByComparingTo("-300.00");
        assertThat(budget().actual()).isEqualByComparingTo("300.00");
        var again = Actors.as(clerk, () -> invoices.prepareVoucher(b.id(), today, null));
        assertThat(again.dvId()).isNotEqualTo(dvB);
    }

    @Test
    void priceVariancesWithinToleranceAreCarriedToTheBudgetAndOthersAreExceptions() {
        var po = po(List.of(item(paper, "10", "200.00")), List.of("200.00"));
        inv.acceptedIar(supply, inspector, po, warehouse, today, "TDR3-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "10", null)));
        assertThat(budget().actual()).isEqualByComparingTo("2000.00");

        // 210 is 10 above the PO price: beyond the synthetic 1.00 per unit tolerance
        var high = Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-C" + sfx, "2100.00", l(line(po, 1), "10", "210.00"))));
        assertThat(high.exceptions()).extracting(InvoiceMatchService.ExceptionView::code).containsExactly("PRICE_VARIANCE");
        // the stated total must agree with the lines too
        var total = Actors.as(clerk, () -> invoices.update(high.id(), invoice(po, "TINV-C" + sfx, "2006.00", l(line(po, 1), "10", "200.50"))));
        assertThat(total.exceptions()).extracting(InvoiceMatchService.ExceptionView::code).containsExactly("TOTAL_MISMATCH");
        var ok = Actors.as(clerk, () -> invoices.update(high.id(), invoice(po, "TINV-C" + sfx, "2005.00", l(line(po, 1), "10", "200.50"))));
        assertThat(ok.matchStatus()).isEqualTo("MATCHED");
        assertThat(ok.lines().get(0).variance()).isEqualByComparingTo("5.00");
        Actors.as(clerk, () -> invoices.submit(ok.id(), null));
        wf.approve(InvoiceMatchService.WORKFLOW, ok.id(), manager);
        assertThat(gl(SUSPENSE)).isEqualByComparingTo("0");
        assertThat(gl(VARIANCE)).isEqualByComparingTo("5.00");
        assertThat(gl(CLEARING)).isEqualByComparingTo("-2005.00");
        assertThat(budget().actual()).isEqualByComparingTo("2005.00");

        var dvId = Actors.as(clerk, () -> invoices.prepareVoucher(ok.id(), today, null)).dvId();
        wf.approve(VoucherService.WORKFLOW, dvId, chief);
        Actors.as(clerk, () -> vouchers.released(dvId, today, "CHK-V" + sfx));
        assertThat(budget().actual()).isEqualByComparingTo("0");
        assertThat(budget().disbursed()).isEqualByComparingTo("2005.00");
    }

    @Test
    void purchaseDiscountsReduceWhatIsPaidAndTheBudgetUsed() {
        var po = po(List.of(item(pen, "50", "10.00")), List.of("10.00"));
        inv.acceptedIar(supply, inspector, po, warehouse, today, "TDR5-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "50", null)));
        assertThat(budget().actual()).isEqualByComparingTo("500.00");
        var tooMuch = Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-F" + sfx, "0.01",
                new InvoiceMatchService.LineInput(line(po, 1), new BigDecimal("50"), new BigDecimal("10.00"), new BigDecimal("500.00")))));
        assertThat(tooMuch.exceptions()).extracting(InvoiceMatchService.ExceptionView::code).contains("DISCOUNT_TOO_LARGE");
        var ok = Actors.as(clerk, () -> invoices.update(tooMuch.id(), invoice(po, "TINV-F" + sfx, "475.00",
                new InvoiceMatchService.LineInput(line(po, 1), new BigDecimal("50"), new BigDecimal("10.00"), new BigDecimal("25.00")))));
        assertThat(ok.matchStatus()).isEqualTo("MATCHED");
        assertThat(ok.totalAmount()).isEqualByComparingTo("475.00");
        assertThat(ok.lines().get(0).payable()).isEqualByComparingTo("475.00");
        Actors.as(clerk, () -> invoices.submit(ok.id(), null));
        wf.approve(InvoiceMatchService.WORKFLOW, ok.id(), manager);
        assertThat(gl(SUSPENSE)).isEqualByComparingTo("0");
        assertThat(gl(DISCOUNT)).isEqualByComparingTo("-25.00");
        assertThat(gl(CLEARING)).isEqualByComparingTo("-475.00");
        assertThat(budget().actual()).isEqualByComparingTo("475.00");
        var dvId = Actors.as(clerk, () -> invoices.prepareVoucher(ok.id(), today, null)).dvId();
        assertThat(Actors.as(clerk, () -> vouchers.get(dvId)).grossAmount()).isEqualByComparingTo("475.00");
        wf.approve(VoucherService.WORKFLOW, dvId, chief);
        Actors.as(clerk, () -> vouchers.released(dvId, today, "CHK-D" + sfx));
        assertThat(budget().actual()).isEqualByComparingTo("0");
        assertThat(budget().disbursed()).isEqualByComparingTo("475.00");
    }

    @Test
    void returnedGoodsAreNotInvoicedAndInvoicedGoodsCannotBeReturned() {
        var fx = new IdentityFixtures(ctx);
        var invApprover = user(fx, "Inventory Approver", "INVENTORY_APPROVER");
        var po = po(List.of(item(pen, "10", "10.00")), List.of("10.00"));
        var iar = inv.acceptedIar(supply, inspector, po, warehouse, today, "TDR6-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "10", null)));
        // 4 go back before the invoice: only 6 can be invoiced
        inv.approveReturn(inv.submittedReturn(supply, iar, 1, "4"), invApprover);
        var ten = Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-G" + sfx, "100.00", l(line(po, 1), "10", "10.00"))));
        assertThat(ten.exceptions()).extracting(InvoiceMatchService.ExceptionView::code).containsExactly("QTY_NOT_RECEIVED");
        var six = Actors.as(clerk, () -> invoices.update(ten.id(), invoice(po, "TINV-G" + sfx, "60.00", l(line(po, 1), "6", "10.00"))));
        assertThat(six.matchStatus()).isEqualTo("MATCHED");
        Actors.as(clerk, () -> invoices.submit(six.id(), null));
        wf.approve(InvoiceMatchService.WORKFLOW, six.id(), manager);
        assertThat(gl(SUSPENSE)).isEqualByComparingTo("0");
        // the 6 left are invoiced: they cannot be returned this way
        assertThatThrownBy(() -> inv.submittedReturn(supply, iar, 1, "1")).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("not yet invoiced");
    }

    @Test
    void aRejectedInvoiceFreesItsNumberAndItsReceipts() {
        var po = po(List.of(item(pen, "5", "10.00")), List.of("10.00"));
        inv.acceptedIar(supply, inspector, po, warehouse, today, "TDR4-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "5", null)));
        var draft = Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-D" + sfx, "50.00", l(line(po, 1), "5", "10.00"))));
        Actors.as(clerk, () -> invoices.submit(draft.id(), null));
        // a second invoice for the same deliveries does not match while the first is pending
        var second = Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-E" + sfx, "50.00", l(line(po, 1), "5", "10.00"))));
        assertThat(second.exceptions()).extracting(InvoiceMatchService.ExceptionView::code).containsExactly("QTY_NOT_RECEIVED");
        // the preparer cannot approve the match
        assertThatThrownBy(() -> wf.approve(InvoiceMatchService.WORKFLOW, draft.id(), clerk)).isInstanceOf(RuntimeException.class);
        wf.reject(InvoiceMatchService.WORKFLOW, draft.id(), manager, "Billing not signed");
        assertThat(Actors.as(clerk, () -> invoices.get(draft.id())).status()).isEqualTo("REJECTED");
        assertThat(Actors.as(clerk, () -> invoices.rematch(second.id())).matchStatus()).isEqualTo("MATCHED");
        var reentered = Actors.as(clerk, () -> invoices.create(invoice(po, "TINV-D" + sfx, "50.00", l(line(po, 1), "5", "10.00"))));
        assertThat(reentered.status()).isEqualTo("DRAFT");
        assertThat(gl(CLEARING)).isEqualByComparingTo("0");
    }

    @Autowired
    DeliveryPenaltyService penalties;
    @Autowired
    PaymentRequestService requests;

    /** TOR 13.13, 13.14: a late delivery is penalized as computed, finalized by AP and approved before its voucher. */
    @Test
    @Tag("TOR-13.13")
    void lateDeliveriesArePenalizedBeforeTheVoucherAndThePenaltyIsWithheld() {
        var po = po(List.of(item(pen, "100", "10.00")), List.of("10.00"));
        // TOR 13.2: a Request for Payment can start from the PO's lines
        var suggestion = Actors.as(clerk, () -> requests.fromPo(po));
        assertThat(suggestion.supplierId()).isEqualTo(supplier);
        assertThat(suggestion.lines()).singleElement().satisfies(l -> {
            assertThat(l.amount()).isEqualByComparingTo("1000.00");
            assertThat(l.computation()).isEqualTo("100 box x 10");
        });
        // the PO was due ten days ago (synthetic: the PO date rules do not allow a past due date to be entered)
        jdbc.sql("UPDATE procurement.purchase_order SET expected_delivery = :d WHERE public_id = :p").param("d", today.minusDays(10)).param("p", po).update();
        inv.acceptedIar(supply, inspector, po, warehouse, today, "TDRL-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "100", null)));
        var a = approvedInvoice(invoice(po, "TINV-L" + sfx, "1000.00", l(line(po, 1), "100", "10.00")));

        // ten days late less two days' grace: 1,000 x 0.001 x 8 = 8.00, within the cap of 100.00
        var assessed = Actors.as(clerk, () -> penalties.assess(a.id()));
        assertThat(assessed.computation().rows()).singleElement().satisfies(r -> {
            assertThat(r.daysLate()).isEqualTo(8);
            assertThat(r.penalty()).isEqualByComparingTo("8.00");
        });
        assertThat(assessed.computation().cap()).isEqualByComparingTo("100.00");
        assertThat(assessed.computation().computed()).isEqualByComparingTo("8.00");
        assertThat(assessed.penalty()).isNull();

        // no voucher until the penalty is decided and approved
        assertThatThrownBy(() -> Actors.as(clerk, () -> invoices.prepareVoucher(a.id(), today, null))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("8.00");
        assertThatThrownBy(() -> Actors.as(clerk, () -> penalties.propose(a.id(), new BigDecimal("5.00"), null))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("differs");
        var proposed = Actors.as(clerk, () -> penalties.propose(a.id(), new BigDecimal("5.00"), "Two days were a force majeure (synthetic)"));
        assertThat(proposed.penalty().status()).isEqualTo("PENDING_APPROVAL");
        assertThatThrownBy(() -> Actors.as(clerk, () -> penalties.propose(a.id(), new BigDecimal("8.00"), null))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> invoices.prepareVoucher(a.id(), today, null))).isInstanceOf(Errors.Conflict.class);
        // the clerk who proposed it cannot approve it (only the Department Manager's permission does)
        assertThatThrownBy(() -> wf.approve(DeliveryPenaltyService.WORKFLOW, proposed.penalty().id(), clerk)).isInstanceOf(RuntimeException.class);
        wf.approve(DeliveryPenaltyService.WORKFLOW, proposed.penalty().id(), manager);
        assertThat(Actors.as(clerk, () -> penalties.assess(a.id())).penalty().status()).isEqualTo("APPROVED");

        // the voucher withholds it and credits the penalty income account
        var dvId = Actors.as(clerk, () -> invoices.prepareVoucher(a.id(), today, null)).dvId();
        var dv = Actors.as(clerk, () -> vouchers.get(dvId));
        assertThat(dv.grossAmount()).isEqualByComparingTo("1000.00");
        assertThat(dv.penaltyAmount()).isEqualByComparingTo("5.00");
        assertThat(dv.netAmount()).isEqualByComparingTo(dv.grossAmount().subtract(dv.taxAmount()).subtract(new BigDecimal("5.00")));
        var before = gl(PENALTY);
        wf.approve(VoucherService.WORKFLOW, dvId, chief);
        assertThat(gl(PENALTY)).isEqualByComparingTo(before.subtract(new BigDecimal("5.00")));
    }

    /** TOR 21.3: the comparative schedule of actual procurement against the annual procurement plan. */
    @Test
    @Tag("TOR-21.3")
    void actualProcurementIsComparedWithTheAnnualProcurementPlan() {
        var csv = "year,fund_code,org_unit_code,item_code,description,account_code,unit,quantity,estimated_cost,mode,schedule\n"
                + today.getYear() + ",OPERATING,TM" + sfx + "," + pen + ",Ballpens,,box,80,900.00,Shopping,Q1\n"
                + today.getYear() + ",OPERATING,TM" + sfx + "," + paper + ",Bond paper,,ream,10,500.00,Shopping,Q3\n";
        var job = Actors.as(budgetOfficer, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "APP_ITEMS", "app" + sfx + ".csv",
                new java.io.ByteArrayInputStream(csv.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id()));
        wf.approve("IMPORT_APP_ITEMS", job.id(), budgetApprover);
        // 100 pens at 10.00 against a plan of 80 for 900.00, and a repair service that is not in the plan
        po(List.of(item(pen, "100", "10.00"), item(null, "1", "300.00")), List.of("10.00", "300.00"));

        // rows as "item|status|ordered quantity|ordered amount|variance", for this test's office
        var c = Actors.as(clerk, () -> new ph.gov.pcso.fas.procurement.internal.ProcTestSupport(ctx).appComparison(today.getYear(), "OPERATING", "TM" + sfx));
        assertThat(c.get("planned")).containsExactlyInAnyOrder(pen + "|OVER_PLAN|100|1000.00|100.00", paper + "|NOT_YET_PROCURED|0|0.00|-500.00");
        assertThat(c.get("unplanned")).containsExactly("ACCOUNT:" + expense + "|NOT_IN_PLAN|1|300.00|300.00");
    }

    @Test
    void settingKeyAndWorkflowAreRegistered() {
        assertThat(jdbc.sql("SELECT COUNT(*) FROM cfg.config_key WHERE config_key = :k").param("k", InvoiceMatchService.TOLERANCE_KEY)
                .query(Long.class).single()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM wf.workflow_definition WHERE document_type = :t").param("t", InvoiceMatchService.WORKFLOW)
                .query(Long.class).single()).isEqualTo(1);
    }
}
