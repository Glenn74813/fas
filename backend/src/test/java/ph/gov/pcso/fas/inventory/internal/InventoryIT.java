package ph.gov.pcso.fas.inventory.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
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
 * Receiving and inventory (TOR 22.4.1, 22.4.2, 22.4.10, 23) on SQL Server: deliveries against a PO with inspection,
 * partial acceptance and duplicate prevention; stock, budget and GL on acceptance; requisition, approval and issue at
 * FIFO and weighted-average cost; stock card, summary, RSMI and reorder alerts; the costing-method control. Items,
 * suppliers, prices and accounts are synthetic test data.
 */
@Tag("TOR-22.4.1")
@Tag("TOR-22.4.10")
@Tag("TOR-23.10")
@Tag("TOR-23.13")
@Tag("TOR-23.14")
@Tag("TOR-23.17")
@Tag("TOR-23.19")
class InventoryIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    MasterDataService master;
    @Autowired
    ReceivingService receiving;
    @Autowired
    IssueService issues;
    @Autowired
    InventoryReports reports;
    @Autowired
    PurchaseOrderApi orders;
    @Autowired
    BudgetApi budget;
    @Autowired
    ReplenishmentService replenishment;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    ph.gov.pcso.fas.shared.security.AccessGuard guard;

    long requisitioner, officer, approver, supply, inspector, invApprover, chief, controller, budgetOfficer, budgetApprover, supplierAdmin,
            supplierApprover, cfgMaker, cfgApprover;
    String sfx, expense, fifoCat, avgCat;
    UUID office, warehouse, supplier;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    ProcTestSupport proc;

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
        budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        cfgMaker = user(fx, "Config Maker", "CONFIG_MAKER");
        cfgApprover = user(fx, "Config Approver", "CONFIG_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var cfg = new ConfigTestSupport(ctx);
        synchronized (InventoryIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '1N-INVIT'").query(Long.class).single() == 0) {
                acct.rule(chief, controller, "INVENTORY", "STOCK", null, null, acct.account(controller, "1N-INVIT", "ASSET", null, true, false, null));
                acct.rule(chief, controller, "INVENTORY", "EXPENSE", null, null, acct.account(controller, "5N-INVIT", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "IAR", "SUSPENSE", null, null, acct.account(controller, "2N-INVIT", "LIABILITY", null, true, false, null));
            }
            for (var s : List.of("PURCHASE_REQUEST", "PURCHASE_ORDER", "IAR", "RIS")) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                    cfg.series(cfgMaker, cfgApprover, s, s, s, List.of("FUND"), s.replace("PURCHASE_REQUEST", "PR").replace("PURCHASE_ORDER", "PO")
                            + "-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        office = new OrgFixtures(ctx).unit(chief, "IO" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5Q" + sfx, "EXPENSE", null, true, false, null);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,IO" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "ib" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "IS" + sfx, "Inventory Supplier " + sfx,
                "3" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, null);
        fifoCat = "F" + sfx;
        avgCat = "W" + sfx;
        Actors.as(supply, () -> master.createCategory(fifoCat, "Supplies (FIFO)", "FIFO"));
        Actors.as(supply, () -> master.createCategory(avgCat, "Supplies (average)", "WEIGHTED_AVERAGE"));
        Actors.as(supply, () -> master.saveItem(null, new MasterDataService.ItemInput("PEN" + sfx, "Ballpen", null, fifoCat, "box", new BigDecimal("20"),
                new BigDecimal("5"), null)));
        Actors.as(supply, () -> master.saveItem(null, new MasterDataService.ItemInput("PAP" + sfx, "Bond paper", null, avgCat, "ream", null, null, null)));
        warehouse = Actors.as(supply, () -> master.saveWarehouse(null, new MasterDataService.WarehouseInput("WH" + sfx, "Main supply room", office, null,
                null))).id();
        proc = new ProcTestSupport(ctx);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private UUID po(List<ProcTestSupport.Item> items, List<String> prices) {
        return proc.approvedPo(requisitioner, officer, approver, "OPERATING", office, items, supplier, prices, today.plusDays(10));
    }

    private ProcTestSupport.Item item(String code, String qty, String estimate) {
        return new ProcTestSupport.Item(office, expense, code, code == null ? "Delivery and installation" : "Item " + code, code == null ? "lot" : "unit",
                qty, estimate);
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND u.public_id = :u""").param("c", code).param("u", office)
                .query(BigDecimal.class).single();
    }

    private long line(UUID poId, int lineNo) {
        return orders.find(poId).orElseThrow().lines().stream().filter(l -> l.lineNo() == lineNo).findFirst().orElseThrow().id();
    }

    private ReceivingService.IarView accepted(UUID poId, String dr, List<ReceivingService.LineInput> lines) {
        var iar = Actors.as(supply, () -> receiving.draft(new ReceivingService.IarInput(poId, warehouse, today, dr, "SI-" + dr, "Inspected", lines)));
        Actors.as(supply, () -> receiving.submit(iar.id()));
        new WorkflowFixtures(ctx).approve(ReceivingService.WORKFLOW, iar.id(), inspector);
        return Actors.as(supply, () -> receiving.get(iar.id()));
    }

    @Test
    void deliveriesAreReceivedThenIssuedAtFifoAndAverageCost() {
        var pen = "PEN" + sfx;
        var pap = "PAP" + sfx;
        var po1 = po(List.of(item(pen, "100", "12.00"), item(pap, "50", "210.00"), item(null, "1", "500.00")), List.of("10.00", "200.00", "500.00"));
        var budgetBefore = budget.availability("OPERATING", office, expense, today);
        assertThat(budgetBefore.commitment()).isEqualByComparingTo("11500.00");

        // first delivery: 60 pens, 30 reams of which 5 fail inspection, and the service
        var iar = accepted(po1, "DR1-" + sfx, List.of(new ReceivingService.LineInput(line(po1, 1), new BigDecimal("60"), null, "B-1", today.plusYears(2)),
                new ReceivingService.LineInput(line(po1, 2), new BigDecimal("30"), new BigDecimal("25"), null, null),
                new ReceivingService.LineInput(line(po1, 3), new BigDecimal("1"), null, null, null)));
        assertThat(iar.status()).isEqualTo("ACCEPTED");
        assertThat(iar.iarNo()).startsWith("IAR-OPERATING-");
        assertThat(orders.find(po1).orElseThrow().status()).isEqualTo("PARTIALLY_SERVED");
        assertThat(gl("1N-INVIT")).isEqualByComparingTo("5600.00");   // 600 pens + 5,000 paper
        assertThat(gl(expense)).isEqualByComparingTo("500.00");       // the service, charged to its PR account
        assertThat(gl("2N-INVIT")).isEqualByComparingTo("-6100.00");  // received, not yet invoiced
        var b = budget.availability("OPERATING", office, expense, today);
        assertThat(b.actual()).isEqualByComparingTo("6100.00");
        assertThat(b.commitment()).isEqualByComparingTo("5400.00");

        // the same delivery receipt cannot be received twice, nor more than is undelivered
        assertThatThrownBy(() -> Actors.as(supply, () -> receiving.draft(new ReceivingService.IarInput(po1, warehouse, today, "DR1-" + sfx, null, null,
                List.of(new ReceivingService.LineInput(line(po1, 1), new BigDecimal("1"), null, null, null)))))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(supply, () -> receiving.draft(new ReceivingService.IarInput(po1, warehouse, today, "DR9-" + sfx, null, null,
                List.of(new ReceivingService.LineInput(line(po1, 1), new BigDecimal("41"), null, null, null)))))).isInstanceOf(Errors.RuleViolation.class);

        // a second PO at a higher price gives the FIFO item a second cost layer
        var po2 = po(List.of(item(pen, "20", "13.00")), List.of("13.00"));
        accepted(po2, "DR2-" + sfx, List.of(new ReceivingService.LineInput(line(po2, 1), new BigDecimal("20"), null, "B-2", null)));

        // requisition: 70 pens and 10 reams; approved; issued by someone other than the requester
        var ris = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "OPERATING", "Office use",
                List.of(new IssueService.LineInput(pen, new BigDecimal("70")), new IssueService.LineInput(pap, new BigDecimal("10"))))));
        Actors.as(requisitioner, () -> issues.submit(ris.id()));
        new WorkflowFixtures(ctx).approve(IssueService.WORKFLOW, ris.id(), invApprover);
        var issued = Actors.as(supply, () -> issues.issue(ris.id(), null));
        assertThat(issued.status()).isEqualTo("ISSUED");
        assertThat(issued.lines().get(0).totalCost()).isEqualByComparingTo("730.00");  // FIFO: 60 x 10.00 + 10 x 13.00
        assertThat(issued.lines().get(1).totalCost()).isEqualByComparingTo("2000.00"); // average 200.00
        assertThat(gl("5N-INVIT")).isEqualByComparingTo("2730.00");
        assertThat(gl("1N-INVIT")).isEqualByComparingTo("3130.00");                     // 5,600 + 260 - 2,730

        var card = Actors.as(supply, () -> reports.stockCard(pen, null, today));
        assertThat(card.lines()).extracting(InventoryReports.CardLine::type).containsExactly("RECEIPT", "RECEIPT", "ISSUE");
        var last = card.lines().get(2);
        assertThat(last.balanceQty()).isEqualByComparingTo("10");
        assertThat(last.balanceCost()).isEqualByComparingTo("130.00");
        assertThat(card.lines().get(0).drNo()).isEqualTo("DR1-" + sfx);
        assertThat(card.lines().get(0).batchNo()).isEqualTo("B-1");

        // 10 pens left is at the reorder point of 20 or below: listed, and the supply officers are alerted
        assertThat(Actors.as(supply, () -> reports.reorder())).extracting(MasterDataService.ItemView::itemCode).contains(pen);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND subject LIKE :s").param("u", supply)
                .param("s", "%" + pen + "%").query(Long.class).single()).isPositive();
        var summary = Actors.as(supply, () -> reports.summary(today));
        assertThat(summary.rows()).filteredOn(r -> r.itemCode().equals(pap)).singleElement().satisfies(r -> {
            assertThat(r.quantity()).isEqualByComparingTo("15");
            assertThat(r.averageCost()).isEqualByComparingTo("200.00");
            assertThat(r.lastDrNo()).isEqualTo("DR1-" + sfx);
        });
        assertThat(Actors.as(supply, () -> reports.rsmi(today, today)).rows()).filteredOn(r -> r.risNo().equals(issued.risNo())).hasSize(2);
        // weighted average: the layer left is worth the balance (15 x 200.00), not what was received
        assertThat(jdbc.sql("SELECT SUM(l.cost_remaining) FROM inv.stock_lot l JOIN inv.item i ON i.id = l.item_id WHERE i.item_code = :c").param("c", pap)
                .query(BigDecimal.class).single()).isEqualByComparingTo("3000.00");

        // more than is in stock cannot be issued
        var big = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "OPERATING", "More paper",
                List.of(new IssueService.LineInput(pap, new BigDecimal("16"))))));
        Actors.as(requisitioner, () -> issues.submit(big.id()));
        new WorkflowFixtures(ctx).approve(IssueService.WORKFLOW, big.id(), invApprover);
        assertThatThrownBy(() -> Actors.as(supply, () -> issues.issue(big.id(), null))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "OUT_OF_STOCK");
        assertThat(Actors.as(supply, () -> issues.issue(big.id(), Map.of(pap, new BigDecimal("15")))).status()).isEqualTo("ISSUED");
    }

    @Test
    void rejectedDeliveryReceivesNothingAndTheRequesterCannotIssue() {
        var pen = "PEN" + sfx;
        var po = po(List.of(item(pen, "10", "10.00")), List.of("10.00"));
        var iar = Actors.as(supply, () -> receiving.draft(new ReceivingService.IarInput(po, warehouse, today, "DRX-" + sfx, null, null,
                List.of(new ReceivingService.LineInput(line(po, 1), new BigDecimal("10"), null, null, null)))));
        Actors.as(supply, () -> receiving.submit(iar.id()));
        new WorkflowFixtures(ctx).reject(ReceivingService.WORKFLOW, iar.id(), inspector, "Wrong item delivered");
        assertThat(Actors.as(supply, () -> receiving.get(iar.id())).status()).isEqualTo("REJECTED");
        assertThat(orders.find(po).orElseThrow().status()).isEqualTo("APPROVED");
        assertThat(gl("1N-INVIT")).isZero();
        // the same delivery receipt can be received again once its IAR was rejected
        accepted(po, "DRX-" + sfx, List.of(new ReceivingService.LineInput(line(po, 1), new BigDecimal("10"), null, null, null)));
        assertThat(orders.find(po).orElseThrow().status()).isEqualTo("SERVED");

        var ris = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "OPERATING", "Office use",
                List.of(new IssueService.LineInput(pen, new BigDecimal("1"))))));
        Actors.as(requisitioner, () -> issues.submit(ris.id()));
        new WorkflowFixtures(ctx).approve(IssueService.WORKFLOW, ris.id(), invApprover);
        assertThatThrownBy(() -> Actors.as(requisitioner, () -> issues.issue(ris.id(), null))).isInstanceOf(Errors.Forbidden.class);
        assertThat(Actors.as(supply, () -> issues.issue(ris.id(), null)).status()).isEqualTo("ISSUED");
    }

    @Test
    void rolesThatPickAnOfficeCanReadTheOrgStructure() {
        for (var u : List.of(requisitioner, supply, invApprover, officer)) {
            assertThat(guard.userCan(u, "org:unit:read", ph.gov.pcso.fas.shared.security.AccessGuard.Scope.ANY)).as("user " + u).isTrue();
        }
    }

    @Test
    void costingMethodChangesOnlyWithApprovalAndNoStock() {
        var cats = Actors.as(supply, () -> master.categories());
        var fifo = cats.stream().filter(c -> c.code().equals(fifoCat)).findFirst().orElseThrow();
        var r = Actors.as(supply, () -> master.requestCostingChange(fifo.id(), "WEIGHTED_AVERAGE", "Align with the PFRS policy"));
        assertThat(r.pendingMethod()).isEqualTo("WEIGHTED_AVERAGE");
        new WorkflowFixtures(ctx).approve(MasterDataService.COSTING_WORKFLOW, fifo.id(), chief);
        assertThat(Actors.as(supply, () -> master.categories())).filteredOn(c -> c.code().equals(fifoCat)).singleElement()
                .satisfies(c -> assertThat(c.costingMethod()).isEqualTo("WEIGHTED_AVERAGE"));

        var po = po(List.of(item("PAP" + sfx, "5", "200.00")), List.of("200.00"));
        accepted(po, "DRC-" + sfx, List.of(new ReceivingService.LineInput(line(po, 1), new BigDecimal("5"), null, null, null)));
        var avg = Actors.as(supply, () -> master.categories()).stream().filter(c -> c.code().equals(avgCat)).findFirst().orElseThrow();
        assertThatThrownBy(() -> Actors.as(supply, () -> master.requestCostingChange(avg.id(), "FIFO", "x"))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "STOCK_ON_HAND");
    }

    @Test
    @Tag("MP-11-10")
    void requisitionsOfABudgetControlledFundChargeTheOfficeBudgetItemByItem() {
        var cfg = new ConfigTestSupport(ctx);
        synchronized (InventoryIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE config_key = 'budget.control-mode' AND scope_ref = 'CHARITY' AND status = 'APPROVED'")
                    .query(Long.class).single() == 0) {
                cfg.approved(cfgMaker, cfgApprover, "budget.control-mode", "CHARITY", "HARD", AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE config_key = :k AND status = 'APPROVED'").param("k", RisControls.BUDGET_KEY)
                    .query(Long.class).single() == 0) {
                assertThatThrownBy(() -> cfg.approved(cfgMaker, cfgApprover, RisControls.BUDGET_KEY, "[\"NOPE\"]", AccountingFixtures.EPOCH))
                        .isInstanceOf(Errors.RuleViolation.class);
                cfg.approved(cfgMaker, cfgApprover, RisControls.BUDGET_KEY, "[\"CHARITY\"]", AccountingFixtures.EPOCH);
            }
        }
        // the office's Charity budget: 100,000 for purchases, 1,000 for supplies used
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",CHARITY,IO" + sfx + "," + expense + ",100000.00\n"
                + today.getYear() + ",CHARITY,IO" + sfx + ",5N-INVIT,1000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "ic" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        var pap = "PAP" + sfx;
        var po = proc.approvedPo(requisitioner, officer, approver, "CHARITY", office, List.of(item(pap, "10", "200.00")), supplier, List.of("200.00"),
                today.plusDays(10));
        accepted(po, "DRC-" + sfx, List.of(new ReceivingService.LineInput(line(po, 1), new BigDecimal("10"), null, null, null)));
        var supplies = (java.util.function.Supplier<BudgetApi.Availability>) () -> Actors.as(supply,
                () -> budget.availability("CHARITY", office, "5N-INVIT", today));

        // 4 reams at the average cost of 200 = 800, within the 1,000
        var first = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "CHARITY", "Charity office supplies",
                List.of(new IssueService.LineInput(pap, new BigDecimal("4"))))));
        assertThat(Actors.as(requisitioner, () -> issues.budgetPreview(first.id()))).singleElement().satisfies(b -> {
            assertThat(b.estimate()).isEqualByComparingTo("800.00");
            assertThat(b.exceeds()).isFalse();
        });
        Actors.as(requisitioner, () -> issues.submit(first.id(), null));
        assertThat(supplies.get().preCommitment()).isEqualByComparingTo("800.00");
        // 2 more reams (400) do not fit the 200 left, and the fund is HARD-controlled
        var second = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "CHARITY", "More",
                List.of(new IssueService.LineInput(pap, new BigDecimal("2"))))));
        assertThatThrownBy(() -> Actors.as(requisitioner, () -> issues.submit(second.id(), "needed"))).isInstanceOf(ph.gov.pcso.fas.shared.error.DomainException.class);
        // a rejected requisition gives its pre-commitment back
        var third = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "CHARITY", "One ream",
                List.of(new IssueService.LineInput(pap, new BigDecimal("1"))))));
        Actors.as(requisitioner, () -> issues.submit(third.id(), null));
        assertThat(supplies.get().preCommitment()).isEqualByComparingTo("1000.00");
        new WorkflowFixtures(ctx).reject(IssueService.WORKFLOW, third.id(), invApprover, "Not needed");
        assertThat(supplies.get().preCommitment()).isEqualByComparingTo("800.00");
        // issued: the 800 becomes actual
        new WorkflowFixtures(ctx).approve(IssueService.WORKFLOW, first.id(), invApprover);
        Actors.as(supply, () -> issues.issue(first.id(), null));
        var after = supplies.get();
        assertThat(after.preCommitment()).isEqualByComparingTo("0.00");
        assertThat(after.actual()).isEqualByComparingTo("800.00");
        assertThat(after.available()).isEqualByComparingTo("200.00");

        // replenishment: a draft PR for 5 reams at the average cost, charged to the inventory account
        var drafted = Actors.as(supply, () -> replenishment.draft(new ReplenishmentService.Request(warehouse, "CHARITY", proc.firstCategory(), null, null,
                List.of(new ReplenishmentService.LineInput(pap, new BigDecimal("5"))))));
        assertThat(drafted.status()).isEqualTo("DRAFT");
        assertThat(proc.prLines(supply, drafted.id())).containsExactly(pap + "|5|200.00|1N-INVIT");
        assertThatThrownBy(() -> Actors.as(requisitioner, () -> replenishment.draft(new ReplenishmentService.Request(warehouse, "CHARITY", null, null, null,
                List.of())))).isInstanceOf(Errors.RuleViolation.class);
        // no Charity ballpens in stock to price from: an estimate must be given
        var pen = "PEN" + sfx;
        assertThatThrownBy(() -> Actors.as(supply, () -> replenishment.draft(new ReplenishmentService.Request(warehouse, "CHARITY", proc.firstCategory(), null,
                null, List.of(new ReplenishmentService.LineInput(pen, new BigDecimal("3"))))))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("estimated unit cost");
        var priced = Actors.as(supply, () -> replenishment.draft(new ReplenishmentService.Request(warehouse, "CHARITY", proc.firstCategory(), null, null,
                List.of(new ReplenishmentService.LineInput(pen, new BigDecimal("3"), new BigDecimal("12.50"))))));
        assertThat(proc.prLines(supply, priced.id())).containsExactly(pen + "|3|12.50|1N-INVIT");
    }

    @Test
    @Tag("MP-11-08")
    void anApprovedRequisitionHoldsItsStockAgainstLaterOnes() {
        var pen = "PEN" + sfx;
        var po = po(List.of(item(pen, "10", "10.00")), List.of("10.00"));
        accepted(po, "DRR-" + sfx, List.of(new ReceivingService.LineInput(line(po, 1), new BigDecimal("10"), null, null, null)));
        var early = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "OPERATING", "Early",
                List.of(new IssueService.LineInput(pen, new BigDecimal("6"))))));
        Actors.as(requisitioner, () -> issues.submit(early.id()));
        new WorkflowFixtures(ctx).approve(IssueService.WORKFLOW, early.id(), invApprover);
        var late = Actors.as(requisitioner, () -> issues.create(new IssueService.RisInput(office, warehouse, "OPERATING", "Late",
                List.of(new IssueService.LineInput(pen, new BigDecimal("6"))))));
        Actors.as(requisitioner, () -> issues.submit(late.id()));
        new WorkflowFixtures(ctx).approve(IssueService.WORKFLOW, late.id(), invApprover);
        var stock = Actors.as(supply, () -> issues.availability(warehouse, "OPERATING")).stream().filter(a -> a.itemCode().equals(pen)).findFirst().orElseThrow();
        assertThat(stock.onHand()).isEqualByComparingTo("10");
        assertThat(stock.reserved()).isEqualByComparingTo("12");
        assertThat(stock.available()).isEqualByComparingTo("-2");
        // the later requisition cannot take the 6 held for the earlier one: only 4 are free for it
        assertThatThrownBy(() -> Actors.as(supply, () -> issues.issue(late.id(), null))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("held for requisitions approved earlier");
        assertThat(Actors.as(supply, () -> issues.issue(late.id(), Map.of(pen, new BigDecimal("4")))).status()).isEqualTo("ISSUED");
        assertThat(Actors.as(supply, () -> issues.issue(early.id(), null)).status()).isEqualTo("ISSUED");
    }

    /** SEC-XBRANCH-INV-01 (Inc 166, TOR 1.6): a branch supply officer counts and sees its own office's warehouses only; another office's count is not found. */
    @Test
    @org.junit.jupiter.api.Tag("TOR-1.6")
    void aBranchCountsItsOwnWarehousesOnly() {
        var counts = ctx.getBean(CountService.class);
        var other = new OrgFixtures(ctx).unit(chief, "IP" + sfx, AccountingFixtures.EPOCH);
        var otherWarehouse = new InvTestSupport(ctx).warehouse(supply, "WP" + sfx, other);
        var mine = Actors.as(supply, () -> counts.open(new CountService.OpenInput(warehouse, "OPERATING", today, "Branch scope " + sfx)));
        var theirs = Actors.as(supply, () -> counts.open(new CountService.OpenInput(otherWarehouse, "OPERATING", today, "Branch scope " + sfx)));
        var fx = new IdentityFixtures(ctx);
        var branch = fx.user("Branch Supply Officer");
        fx.activeGrant(branch, "SUPPLY_OFFICER", ctx.getBean(ph.gov.pcso.fas.identity.OrgScopeResolver.class).idOf(office).orElseThrow(), true);
        assertThat(Actors.as(branch, () -> counts.list(null))).extracting(CountService.CountView::id).contains(mine.id()).doesNotContain(theirs.id());
        assertThat(Actors.as(supply, () -> counts.list(null))).extracting(CountService.CountView::id).contains(mine.id(), theirs.id());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Actors.as(branch, () -> counts.get(theirs.id())))
                .isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.NotFound.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Actors.as(branch, () -> counts.open(new CountService.OpenInput(otherWarehouse, "OPERATING",
                today, "Not mine " + sfx)))).isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.Forbidden.class);
    }
}
