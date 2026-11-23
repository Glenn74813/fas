package ph.gov.pcso.fas.inventory.internal;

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
import ph.gov.pcso.fas.inventory.ReceiptApi;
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
 * Transfers between warehouses, adjustments, physical counts and purchase returns (TOR 22.4.8, 23.20) on SQL Server,
 * with stock, cost layers, GL and budget checked. Items, prices and accounts are synthetic test data.
 */
@Tag("TOR-22.4.8")
@Tag("TOR-23.20")
@Tag("TOR-23.22")
class InventoryMovementsIT extends SqlServerIntegrationTest {

    static final String STOCK = "1N-INVIT";   // the INVENTORY rules are global, shared with InventoryIT
    static final String SUSPENSE = "2N-INVIT";
    static final String LOSS = "5N-ADJIT";
    static final String GAIN = "4N-ADJIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    StockMovementService movements;
    @Autowired
    CountService counts;
    @Autowired
    MasterDataService master;
    @Autowired
    PurchaseOrderApi orders;
    @Autowired
    ReceiptApi receipts;
    @Autowired
    BudgetApi budget;
    @Autowired
    JdbcClient jdbc;

    long requisitioner, officer, approver, supply, inspector, invApprover, chief, controller;
    String sfx, expense, pen, paper;
    UUID officeA, officeB, whA, whB, supplier;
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
        invApprover = user(fx, "Inventory Approver", "INVENTORY_APPROVER");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (InventoryMovementsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            var cfg = new ConfigTestSupport(ctx);
            var maker = user(fx, "Config Maker", "CONFIG_MAKER");
            var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", STOCK).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "INVENTORY", "STOCK", null, null, acct.account(controller, STOCK, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "INVENTORY", "EXPENSE", null, null, acct.account(controller, "5N-INVIT", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "IAR", "SUSPENSE", null, null, acct.account(controller, SUSPENSE, "LIABILITY", null, true, false, null));
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", LOSS).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "INVENTORY", "ADJUSTMENT_LOSS", null, null, acct.account(controller, LOSS, "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "INVENTORY", "ADJUSTMENT_GAIN", null, null, acct.account(controller, GAIN, "INCOME", null, true, false, null));
            }
            for (var s : List.of("PURCHASE_REQUEST", "PURCHASE_ORDER", "IAR", StockMovementService.TRANSFER_SERIES, StockMovementService.ADJUSTMENT_SERIES,
                    StockMovementService.RETURN_SERIES, CountService.SERIES)) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                    var prefix = switch (s) {
                        case "PURCHASE_REQUEST" -> "PR";
                        case "PURCHASE_ORDER" -> "PO";
                        case "STOCK_TRANSFER" -> "ST";
                        case "STOCK_ADJUSTMENT" -> "SA";
                        case "PURCHASE_RETURN" -> "RTS";
                        case "PHYSICAL_COUNT" -> "PC";
                        default -> s;
                    };
                    cfg.series(maker, checker, s, s, s, List.of("FUND"), prefix + "-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        var orgFx = new OrgFixtures(ctx);
        officeA = orgFx.unit(chief, "MA" + sfx, AccountingFixtures.EPOCH);
        officeB = orgFx.unit(chief, "MB" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5M" + sfx, "EXPENSE", null, true, false, null);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,MA" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "mv" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "MS" + sfx, "Movement Supplier " + sfx,
                "5" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, null);
        inv = new InvTestSupport(ctx);
        pen = "MPEN" + sfx;
        paper = "MPAP" + sfx;
        inv.category(supply, "MF" + sfx, "FIFO");
        inv.category(supply, "MW" + sfx, "WEIGHTED_AVERAGE");
        inv.item(supply, pen, "MF" + sfx, "box");
        inv.item(supply, paper, "MW" + sfx, "ream");
        whA = inv.warehouse(supply, "MWA" + sfx, officeA);
        whB = inv.warehouse(supply, "MWB" + sfx, officeB);
        proc = new ProcTestSupport(ctx);
        wf = new WorkflowFixtures(ctx);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private UUID po(List<ProcTestSupport.Item> items, List<String> prices) {
        return proc.approvedPo(requisitioner, officer, approver, "OPERATING", officeA, items, supplier, prices, today.plusDays(10));
    }

    private ProcTestSupport.Item item(String code, String qty, String estimate) {
        return new ProcTestSupport.Item(officeA, expense, code, code == null ? "Repair service" : "Item " + code, code == null ? "lot" : "unit", qty, estimate);
    }

    private long line(UUID poId, int lineNo) {
        return orders.find(poId).orElseThrow().lines().stream().filter(l -> l.lineNo() == lineNo).findFirst().orElseThrow().id();
    }

    private String received(String itemCode, String qty, String price, String dr) {
        var po = po(List.of(item(itemCode, qty, price)), List.of(price));
        return inv.acceptedIar(supply, inspector, po, whA, today, dr, List.of(new InvTestSupport.Delivered(line(po, 1), qty, null)));
    }

    private BigDecimal gl(String code, UUID unit) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND u.public_id = :u""").param("c", code).param("u", unit)
                .query(BigDecimal.class).single();
    }

    private BigDecimal[] stock(String itemCode, UUID warehouse) {
        return jdbc.sql("""
                SELECT b.quantity, b.total_cost FROM inv.stock_balance b JOIN inv.item i ON i.id = b.item_id JOIN inv.warehouse w ON w.id = b.warehouse_id
                WHERE i.item_code = :i AND w.public_id = :w AND b.fund_code = 'OPERATING'""").param("i", itemCode).param("w", warehouse)
                .query((rs, n) -> new BigDecimal[] {rs.getBigDecimal(1), rs.getBigDecimal(2)}).optional()
                .orElse(new BigDecimal[] {BigDecimal.ZERO, BigDecimal.ZERO});
    }

    private StockMovementService.DocView approved(StockMovementService.DocView draft, String workflow, long by) {
        Actors.as(supply, () -> movements.submit(draft.id()));
        wf.approve(workflow, draft.id(), by);
        return Actors.as(supply, () -> movements.get(draft.id()));
    }

    private static StockMovementService.ItemQty q(String item, String qty) {
        return new StockMovementService.ItemQty(item, new BigDecimal(qty));
    }

    @Test
    void transfersKeepFifoLayersAndAdjustmentsCostThem() {
        received(pen, "10", "10.00", "MDR1-" + sfx);
        received(pen, "10", "13.00", "MDR2-" + sfx);
        assertThat(gl(STOCK, officeA)).isEqualByComparingTo("230.00");

        // 15 boxes to the other office's warehouse: the 10 at 10.00 and 5 at 13.00 go, with their receipt dates
        var t = Actors.as(supply, () -> movements.createTransfer(new StockMovementService.TransferInput(whA, whB, "OPERATING", today, "Stock the branch",
                List.of(q(pen, "15")))));
        assertThatThrownBy(() -> Actors.as(supply, () -> movements.createTransfer(new StockMovementService.TransferInput(whA, whB, "OPERATING", today,
                "Too many", List.of(q(pen, "21")))))).isInstanceOf(Errors.RuleViolation.class);
        var done = approved(t, StockMovementService.TRANSFER_WORKFLOW, invApprover);
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(done.docNo()).startsWith("ST-OPERATING-");
        assertThat(done.lines().get(0).amount()).isEqualByComparingTo("165.00");
        assertThat(stock(pen, whA)[1]).isEqualByComparingTo("65.00");
        assertThat(stock(pen, whB)[0]).isEqualByComparingTo("15");
        assertThat(gl(STOCK, officeA)).isEqualByComparingTo("65.00");
        assertThat(gl(STOCK, officeB)).isEqualByComparingTo("165.00");

        // removing 12 from the branch costs 10 × 10.00 + 2 × 13.00: the FIFO layers survived the transfer
        var loss = approved(Actors.as(supply, () -> movements.createAdjustment(new StockMovementService.AdjustmentInput(whB, "OPERATING", today,
                "Water damage", List.of(new StockMovementService.AdjustmentLineInput(pen, new BigDecimal("-12"), null))))),
                StockMovementService.ADJUSTMENT_WORKFLOW, chief);
        assertThat(loss.lines().get(0).amount()).isEqualByComparingTo("126.00");
        assertThat(gl(LOSS, officeB)).isEqualByComparingTo("126.00");
        assertThat(gl(STOCK, officeB)).isEqualByComparingTo("39.00");

        // found: 2 boxes in the head office at the stated cost; paper cannot be added without a cost, none being on hand
        var gain = approved(Actors.as(supply, () -> movements.createAdjustment(new StockMovementService.AdjustmentInput(whA, "OPERATING", today,
                "Found during housekeeping", List.of(new StockMovementService.AdjustmentLineInput(pen, new BigDecimal("2"), new BigDecimal("13.00")))))),
                StockMovementService.ADJUSTMENT_WORKFLOW, chief);
        assertThat(gain.lines().get(0).amount()).isEqualByComparingTo("26.00");
        assertThat(gl(GAIN, officeA)).isEqualByComparingTo("-26.00");
        assertThat(stock(pen, whA)[0]).isEqualByComparingTo("7");
        assertThatThrownBy(() -> Actors.as(supply, () -> movements.createAdjustment(new StockMovementService.AdjustmentInput(whA, "OPERATING", today,
                "Found", List.of(new StockMovementService.AdjustmentLineInput(paper, new BigDecimal("1"), null))))))
                .isInstanceOf(Errors.RuleViolation.class);
        // the preparer cannot approve their own adjustment
        var own = Actors.as(supply, () -> movements.createAdjustment(new StockMovementService.AdjustmentInput(whA, "OPERATING", today, "Test",
                List.of(new StockMovementService.AdjustmentLineInput(pen, new BigDecimal("-1"), null)))));
        Actors.as(supply, () -> movements.submit(own.id()));
        assertThatThrownBy(() -> wf.approve(StockMovementService.ADJUSTMENT_WORKFLOW, own.id(), supply)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void aPhysicalCountBecomesAnAdjustment() {
        received(pen, "10", "10.00", "MDR3-" + sfx);
        received(paper, "4", "200.00", "MDR4-" + sfx);
        var c = Actors.as(supply, () -> counts.open(new CountService.OpenInput(whA, "OPERATING", today, "Year-end count")));
        assertThat(c.lines()).extracting(CountService.LineView::itemCode).containsExactlyInAnyOrder(pen, paper);
        assertThatThrownBy(() -> Actors.as(supply, () -> counts.open(new CountService.OpenInput(whA, "OPERATING", today, null))))
                .isInstanceOf(Errors.Conflict.class);
        Actors.as(supply, () -> counts.record(c.id(), List.of(new CountService.Entry(pen, new BigDecimal("9"), null, "one box missing"))));
        assertThatThrownBy(() -> Actors.as(supply, () -> counts.submit(c.id()))).isInstanceOf(Errors.RuleViolation.class); // paper not counted
        var sheet = Actors.as(supply, () -> counts.record(c.id(), List.of(new CountService.Entry(paper, new BigDecimal("5"), null, null))));
        assertThat(sheet.shortageValue()).isEqualByComparingTo("10.00");
        assertThat(sheet.overageValue()).isEqualByComparingTo("200.00");
        Actors.as(supply, () -> counts.submit(c.id()));
        wf.approve(CountService.WORKFLOW, c.id(), chief);
        var after = Actors.as(supply, () -> counts.get(c.id()));
        assertThat(after.status()).isEqualTo("APPROVED");
        assertThat(after.adjustmentNo()).startsWith("SA-OPERATING-");
        assertThat(stock(pen, whA)[0]).isEqualByComparingTo("9");
        assertThat(stock(paper, whA)[0]).isEqualByComparingTo("5");
        assertThat(stock(paper, whA)[1]).isEqualByComparingTo("1000.00");
        assertThat(gl(LOSS, officeA)).isEqualByComparingTo("10.00");
        assertThat(gl(GAIN, officeA)).isEqualByComparingTo("-200.00");

        // a count whose items moved after it opened cannot be approved
        var stale = Actors.as(supply, () -> counts.open(new CountService.OpenInput(whA, "OPERATING", today, null)));
        Actors.as(supply, () -> counts.record(stale.id(), List.of(new CountService.Entry(pen, new BigDecimal("9"), null, null),
                new CountService.Entry(paper, new BigDecimal("5"), null, null))));
        approved(Actors.as(supply, () -> movements.createAdjustment(new StockMovementService.AdjustmentInput(whA, "OPERATING", today, "Damaged",
                List.of(new StockMovementService.AdjustmentLineInput(pen, new BigDecimal("-1"), null))))), StockMovementService.ADJUSTMENT_WORKFLOW, chief);
        Actors.as(supply, () -> counts.submit(stale.id()));
        assertThatThrownBy(() -> wf.approve(CountService.WORKFLOW, stale.id(), chief)).hasMessageContaining(pen);
    }

    @Test
    void purchaseReturnsReverseTheReceiptAndReopenThePo() {
        var po = po(List.of(item(pen, "20", "10.00"), item(null, "1", "500.00")), List.of("10.00", "500.00"));
        var iarNo = inv.acceptedIar(supply, inspector, po, whA, today, "MDR5-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "20", null),
                new InvTestSupport.Delivered(line(po, 2), "1", null)));
        assertThat(orders.find(po).orElseThrow().status()).isEqualTo("SERVED");
        assertThat(gl(SUSPENSE, officeA)).isEqualByComparingTo("-700.00");
        var iarId = inv.iarId(supply, iarNo);
        var returnable = Actors.as(supply, () -> movements.returnable(iarId));
        assertThat(returnable.lines()).hasSize(2);

        assertThatThrownBy(() -> Actors.as(supply, () -> movements.createReturn(new StockMovementService.ReturnInput(iarId, today, "Defective",
                List.of(new StockMovementService.ReturnLineInput(1, new BigDecimal("21"))))))).isInstanceOf(Errors.RuleViolation.class);
        var ret = approved(Actors.as(supply, () -> movements.createReturn(new StockMovementService.ReturnInput(iarId, today, "5 boxes defective; service redone",
                List.of(new StockMovementService.ReturnLineInput(1, new BigDecimal("5")), new StockMovementService.ReturnLineInput(2, BigDecimal.ONE))))),
                StockMovementService.RETURN_WORKFLOW, invApprover);
        assertThat(ret.docNo()).startsWith("RTS-OPERATING-");
        assertThat(ret.lines().get(0).amount()).isEqualByComparingTo("50.00");
        assertThat(ret.lines().get(0).costOut()).isEqualByComparingTo("50.00");
        assertThat(stock(pen, whA)[0]).isEqualByComparingTo("15");
        assertThat(gl(SUSPENSE, officeA)).isEqualByComparingTo("-150.00");
        assertThat(gl(STOCK, officeA)).isEqualByComparingTo("150.00");
        assertThat(gl(expense, officeA)).isEqualByComparingTo("0");     // the service charge is reversed
        var b = budget.availability("OPERATING", officeA, expense, today);
        assertThat(b.actual()).isEqualByComparingTo("150.00");
        assertThat(b.commitment()).isEqualByComparingTo("550.00");       // back on the PO, awaiting the replacement
        var o = orders.find(po).orElseThrow();
        assertThat(o.status()).isEqualTo("PARTIALLY_SERVED");
        assertThat(o.lines().get(0).undelivered()).isEqualByComparingTo("5");
        var net = receipts.accepted(po);
        assertThat(net).hasSize(1);
        assertThat(net.get(0).quantity()).isEqualByComparingTo("15");
        assertThat(net.get(0).amount()).isEqualByComparingTo("150.00");
        // what is left can be returned, but no more
        assertThat(Actors.as(supply, () -> movements.returnable(iarId)).lines().get(0).returnable()).isEqualByComparingTo("15");
    }

    @Autowired
    InventoryAnalysis analysis;

    /** TOR 23.18, 23.22(5), 23.25: valuation with its cost layers, reconciliation with the ledger and across warehouses, ad hoc reports. */
    @Test
    @Tag("TOR-23.25")
    void inventoryIsValuedReconciledWithTheLedgerAndAnalysedAdHoc() {
        var before = Actors.as(supply, () -> analysis.reconcile(today, "OPERATING")).ledger().stream().filter(r -> r.account().equals(STOCK)).findFirst()
                .map(InventoryAnalysis.GlRow::difference).orElse(BigDecimal.ZERO.setScale(2));
        received(pen, "10", "10.00", "VDR1-" + sfx);
        received(pen, "10", "13.00", "VDR2-" + sfx);
        received(paper, "5", "20.00", "VDR3-" + sfx);

        // valuation of the FIFO category: 230.00 in two layers, with their supplier and delivery receipts
        var v = Actors.as(supply, () -> analysis.valuation(today, "OPERATING", "MF" + sfx));
        assertThat(v.rows()).singleElement().satisfies(r -> {
            assertThat(r.itemCode()).isEqualTo(pen);
            assertThat(r.quantity()).isEqualByComparingTo("20");
            assertThat(r.unitCost()).isEqualByComparingTo("11.5");
            assertThat(r.value()).isEqualByComparingTo("230.00");
        });
        assertThat(v.categories()).singleElement().satisfies(c -> assertThat(c.costingMethod()).isEqualTo("FIFO"));
        assertThat(v.layersShown()).isTrue();
        assertThat(v.layers()).extracting(InventoryAnalysis.Layer::drNo).containsExactly("VDR1-" + sfx, "VDR2-" + sfx);
        assertThat(v.layers()).allSatisfy(l -> assertThat(l.supplier()).isEqualTo("Movement Supplier " + sfx));
        // as of yesterday nothing was on hand yet, and past layers are not shown
        var past = Actors.as(supply, () -> analysis.valuation(today.minusDays(1), "OPERATING", "MF" + sfx));
        assertThat(past.rows()).isEmpty();
        assertThat(past.layersShown()).isFalse();

        // reconciliation: the records agree with the movements, the ledger difference did not move, the warehouse total is there
        var t = Actors.as(supply, () -> movements.createTransfer(new StockMovementService.TransferInput(whA, whB, "OPERATING", today, "Pending (test)",
                List.of(q(pen, "1")))));
        var r = Actors.as(supply, () -> analysis.reconcile(today, "OPERATING"));
        assertThat(r.differences()).noneSatisfy(d -> assertThat(d.itemCode()).isIn(pen, paper));
        assertThat(r.itemsChecked()).isPositive();
        assertThat(r.ledger()).filteredOn(g -> g.account().equals(STOCK)).singleElement().satisfies(g -> assertThat(g.difference()).isEqualByComparingTo(before));
        assertThat(r.warehouses()).filteredOn(w -> w.warehouseCode().equals("MWA" + sfx)).singleElement()
                .satisfies(w -> assertThat(w.totalValue()).isEqualByComparingTo("330.00"));
        assertThat(r.pending()).anySatisfy(p -> {
            assertThat(p.docType()).isEqualTo("TRANSFER");
            assertThat(p.fromWarehouse()).isEqualTo("MWA" + sfx);
        });
        Actors.as(supply, () -> movements.cancel(t.id(), "Not needed"));

        // ad hoc: what came in today, by item and movement type
        var a = Actors.as(supply, () -> analysis.adhoc(today, today, "OPERATING", List.of("ITEM", "TYPE"), List.of("RECEIPT")));
        assertThat(a.rows()).filteredOn(x -> x.group().get("ITEM").equals(pen)).singleElement().satisfies(x -> {
            assertThat(x.quantityIn()).isEqualByComparingTo("20");
            assertThat(x.valueIn()).isEqualByComparingTo("230.00");
            assertThat(x.movements()).isEqualTo(2);
        });
        assertThatThrownBy(() -> Actors.as(supply, () -> analysis.adhoc(today, today, null, List.of("COLOUR"), null))).isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void settingKeysAndWorkflowsAreRegistered() {
        for (var t : List.of(StockMovementService.TRANSFER_WORKFLOW, StockMovementService.ADJUSTMENT_WORKFLOW, StockMovementService.RETURN_WORKFLOW,
                CountService.WORKFLOW)) {
            assertThat(jdbc.sql("SELECT COUNT(*) FROM wf.workflow_definition WHERE document_type = :t").param("t", t).query(Long.class).single()).isEqualTo(1);
        }
    }
}
