package ph.gov.pcso.fas.fixedassets.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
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
import ph.gov.pcso.fas.accountsreceivable.internal.ArTestSupport;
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
 * PPE and semi-expendable property (TOR 22) on SQL Server: registration from accepted deliveries and as opening
 * balances, PAR/ICS with the semi-expendable expense and its reversal, transfers between offices with the GL moving,
 * monthly depreciation, disposal with gain or loss, and the property card and employee accountability reports.
 * Classes, lives, prices, accounts and employees are synthetic test data.
 */
@Tag("TOR-22.1.2")
@Tag("TOR-22.5.1")
@Tag("TOR-22.7.1")
@Tag("TOR-22.9.2")
class FixedAssetsIT extends SqlServerIntegrationTest {

    static final String ACCUM = "1F-ACCIT";
    static final String DEP_EXPENSE = "5F-DEPIT";
    static final String SEMI_EXPENSE = "5F-SEMIT";
    static final String PROCEEDS = "1F-PRCIT";
    static final String GAIN = "4F-GAINIT";
    static final String LOSS = "5F-LOSSIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    RegisterService register;
    @Autowired
    AccountabilityService accountability;
    @Autowired
    TransferService transfers;
    @Autowired
    DepreciationService depreciation;
    @Autowired
    DisposalService disposals;
    @Autowired
    FaReports reports;
    @Autowired
    PurchaseOrderApi orders;
    @Autowired
    JdbcClient jdbc;

    long requisitioner, officer, approver, supply, inspector, property, propertyApprover, chief, controller;
    String sfx, ppeAccount, semiAccount, ppeClass, semiClass;
    UUID officeA, officeB, supplier, warehouse, emp1, emp2;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        requisitioner = user(fx, "Requisitioner", "REQUISITIONER");
        officer = user(fx, "Procurement Officer", "PROCUREMENT_OFFICER");
        approver = user(fx, "Procurement Approver", "PROCUREMENT_APPROVER");
        supply = user(fx, "Supply Officer", "SUPPLY_OFFICER");
        inspector = user(fx, "Inspection Officer", "INSPECTION_OFFICER");
        property = user(fx, "Property Officer", "PROPERTY_OFFICER");
        propertyApprover = user(fx, "Property Approver", "PROPERTY_APPROVER");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var arAcct = user(fx, "AR Accountant", "AR_ACCOUNTANT");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var cfg = new ConfigTestSupport(ctx);
        synchronized (FixedAssetsIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            var maker = user(fx, "Config Maker", "CONFIG_MAKER");
            var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '1N-INVIT'").query(Long.class).single() == 0) {
                acct.rule(chief, controller, "INVENTORY", "STOCK", null, null, acct.account(controller, "1N-INVIT", "ASSET", null, true, false, null));
                acct.rule(chief, controller, "INVENTORY", "EXPENSE", null, null, acct.account(controller, "5N-INVIT", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "IAR", "SUSPENSE", null, null, acct.account(controller, "2N-INVIT", "LIABILITY", null, true, false, null));
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", ACCUM).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "FA", "ACCUMULATED_DEPRECIATION", null, null, acct.account(controller, ACCUM, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "FA", "DEPRECIATION_EXPENSE", null, null, acct.account(controller, DEP_EXPENSE, "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "FA", "SEMI_EXPENSE", null, null, acct.account(controller, SEMI_EXPENSE, "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "FA", "DISPOSAL_PROCEEDS", null, null, acct.account(controller, PROCEEDS, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "FA", "DISPOSAL_GAIN", null, null, acct.account(controller, GAIN, "INCOME", null, true, false, null));
                acct.rule(chief, controller, "FA", "DISPOSAL_LOSS", null, null, acct.account(controller, LOSS, "EXPENSE", null, true, false, null));
                cfg.approved(maker, checker, Fa.POLICY_KEY, "{\"start\":\"NEXT_MONTH\"}", AccountingFixtures.EPOCH);
                cfg.approved(maker, checker, Fa.MODES_KEY, "[{\"code\":\"PUBLIC_AUCTION\",\"name\":\"Public auction\",\"proceeds\":true},"
                        + "{\"code\":\"DESTRUCTION\",\"name\":\"Destruction\",\"proceeds\":false}]", AccountingFixtures.EPOCH);
            }
            for (var s : List.of("PURCHASE_REQUEST", "PURCHASE_ORDER", "IAR", Fa.PROPERTY_SERIES, Fa.PAR_SERIES, Fa.ICS_SERIES, Fa.TRANSFER_SERIES,
                    Fa.DISPOSAL_SERIES)) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                    var dims = s.equals(Fa.PROPERTY_SERIES) ? List.of("FUND", "CLASS") : List.of("FUND");
                    var format = switch (s) {
                        case "PURCHASE_REQUEST" -> "PR-{FUND}-{YYYY}-{SEQ:5}";
                        case "PURCHASE_ORDER" -> "PO-{FUND}-{YYYY}-{SEQ:5}";
                        case Fa.PROPERTY_SERIES -> "{YYYY}-{CLASS}-{FUND}-{SEQ:6}";
                        case Fa.TRANSFER_SERIES -> "PTR-{FUND}-{YYYY}-{SEQ:5}";
                        case Fa.DISPOSAL_SERIES -> "DSP-{FUND}-{YYYY}-{SEQ:5}";
                        default -> s + "-{FUND}-{YYYY}-{SEQ:5}";
                    };
                    cfg.series(maker, checker, s, s, s, dims, format, AccountingFixtures.EPOCH);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        var orgFx = new OrgFixtures(ctx);
        officeA = orgFx.unit(chief, "FA" + sfx, AccountingFixtures.EPOCH);
        officeB = orgFx.unit(chief, "FB" + sfx, AccountingFixtures.EPOCH);
        ppeAccount = acct.account(controller, "1P" + sfx, "ASSET", null, true, false, null);
        semiAccount = acct.account(controller, "1S" + sfx, "ASSET", null, true, false, null);
        ppeClass = "ICT" + sfx;
        semiClass = "FUR" + sfx;
        acct.rule(chief, controller, "FA", "ASSET", null, ppeClass, ppeAccount);
        acct.rule(chief, controller, "FA", "ASSET", null, semiClass, semiAccount);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,FA" + sfx + "," + ppeAccount + ",500000.00\n"
                + today.getYear() + ",OPERATING,FA" + sfx + "," + semiAccount + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "fa" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "FS" + sfx, "Property Supplier " + sfx,
                "6" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, null);
        warehouse = new InvTestSupport(ctx).warehouse(supply, "FWH" + sfx, officeA);
        var ar = new ArTestSupport(ctx);
        emp1 = ar.employee(arAcct, "FE1" + sfx, "Employee One " + sfx, officeA, null);
        emp2 = ar.employee(arAcct, "FE2" + sfx, "Employee Two " + sfx, officeB, null);
        wf = new WorkflowFixtures(ctx);
        // the classes, approved by the chief accountant
        var ppe = Actors.as(property, () -> register.requestClass(new RegisterService.ClassInput(ppeClass, "ICT equipment (test)", "PPE", 60, new BigDecimal("5"))));
        var semi = Actors.as(property, () -> register.requestClass(new RegisterService.ClassInput(semiClass, "Furniture, semi-expendable (test)", "SEMI_EXPENDABLE",
                60, null)));
        wf.approve(Fa.CLASS_WORKFLOW, ppe.id(), chief);
        wf.approve(Fa.CLASS_WORKFLOW, semi.id(), chief);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private BigDecimal gl(String code, UUID unit) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND u.public_id = :u""").param("c", code).param("u", unit)
                .query(BigDecimal.class).single();
    }

    private long line(UUID poId, int lineNo) {
        return orders.find(poId).orElseThrow().lines().stream().filter(l -> l.lineNo() == lineNo).findFirst().orElseThrow().id();
    }

    /** 2 laptops at 60,000 (PPE account) and 3 chairs at 4,000 (semi-expendable account), received and accepted. */
    private String delivered() {
        var po = new ProcTestSupport(ctx).approvedPo(requisitioner, officer, approver, "OPERATING", officeA, List.of(
                new ProcTestSupport.Item(officeA, ppeAccount, null, "Laptop computer " + sfx, "unit", "2", "60000.00"),
                new ProcTestSupport.Item(officeA, semiAccount, null, "Office chair " + sfx, "piece", "3", "4000.00")), supplier, List.of("60000.00", "4000.00"),
                today.plusDays(10));
        return new InvTestSupport(ctx).acceptedIar(supply, inspector, po, warehouse, today, "FDR-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "2", null),
                new InvTestSupport.Delivered(line(po, 2), "3", null)));
    }

    private RegisterService.Registrable registrable(String iarNo, String description) {
        return Actors.as(property, () -> register.registrable()).stream().filter(r -> r.iarNo().equals(iarNo) && r.description().startsWith(description))
                .findFirst().orElseThrow();
    }

    private static List<RegisterService.UnitInput> units(String... serials) {
        return java.util.Arrays.stream(serials).map(s -> new RegisterService.UnitInput(s, null, "Room 1")).toList();
    }

    /** TOR 22.3.2: a laptop catalogued in the item master (not stocked) keeps its code from the request to the register. */
    @Test
    @org.junit.jupiter.api.Tag("TOR-22.3.2")
    void aCataloguedItemKeepsItsCodeFromTheRequestToTheRegisterWithoutEnteringStock() {
        var inv = new InvTestSupport(ctx);
        inv.category(supply, "IT" + sfx, "FIFO");
        var code = "LAP" + sfx;
        inv.catalogued(supply, code, "IT" + sfx, "unit");
        var po = new ProcTestSupport(ctx).approvedPo(requisitioner, officer, approver, "OPERATING", officeA, List.of(
                new ProcTestSupport.Item(officeA, ppeAccount, code, "Laptop computer " + sfx, "unit", "1", "60000.00")), supplier, List.of("60000.00"),
                today.plusDays(10));
        var iar = inv.acceptedIar(supply, inspector, po, warehouse, today, "CDR-" + sfx, List.of(new InvTestSupport.Delivered(line(po, 1), "1", null)));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM inv.stock_movement m JOIN inv.item i ON i.id = m.item_id WHERE i.item_code = :c").param("c", code)
                .query(Long.class).single()).isZero();
        var laptop = registrable(iar, "Laptop");
        var pcs = Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(laptop.iarLineId(), ppeClass, officeA, null, null,
                units("SN-C1"))));
        assertThat(pcs).singleElement().satisfies(a -> assertThat(a.itemCode()).isEqualTo(code));
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("60000.00");
    }

    @Test
    void deliveriesBecomePropertyIssuedOnParAndIcsAndTransferred() {
        var iar = delivered();
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("120000.00");
        assertThat(gl(semiAccount, officeA)).isEqualByComparingTo("12000.00");
        var laptops = registrable(iar, "Laptop");
        var chairs = registrable(iar, "Office chair");
        assertThat(laptops.accountCode()).isEqualTo(ppeAccount);

        // the class must be the one whose account the delivery was charged to
        assertThatThrownBy(() -> Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(laptops.iarLineId(), semiClass, officeA, null,
                null, units("SN-1"))))).isInstanceOf(Errors.RuleViolation.class).hasMessageContaining(ppeAccount);
        var pcs = Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(laptops.iarLineId(), ppeClass, officeA, null,
                today.plusYears(3).toString(), units("SN-1", "SN-2"))));
        assertThat(pcs).hasSize(2);
        assertThat(pcs.get(0).propertyNo()).startsWith(today.getYear() + "-" + ppeClass + "-OPERATING-");
        assertThat(pcs.get(0).acquisitionCost()).isEqualByComparingTo("60000.00");
        assertThat(pcs.get(0).residualValue()).isEqualByComparingTo("3000.00");
        assertThat(pcs.get(0).depreciationStart()).isEqualTo(YearMonth.from(today).plusMonths(1).atEndOfMonth());
        // a delivery cannot be registered twice
        assertThatThrownBy(() -> Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(laptops.iarLineId(), ppeClass, officeA,
                null, null, units("SN-3"))))).isInstanceOf(Errors.RuleViolation.class);
        var seats = Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(chairs.iarLineId(), semiClass, officeA, null, null,
                units("C1", "C2", "C3"))));
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("120000.00"); // registration posts nothing: the IAR did

        // PAR for a laptop: no entry; acknowledged by the end-user
        var par = Actors.as(property, () -> accountability.create(new AccountabilityService.AccInput(emp1, today, null, List.of(pcs.get(0).id()))));
        assertThat(par.type()).isEqualTo("PAR");
        var parIssued = Actors.as(property, () -> accountability.issue(par.id()));
        assertThat(parIssued.docNo()).startsWith("PAR-OPERATING-");
        assertThat(Actors.as(property, () -> accountability.acknowledge(par.id(), "Employee One", today)).status()).isEqualTo("ACKNOWLEDGED");
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("120000.00");
        // PPE and semi-expendables do not mix on one document
        assertThatThrownBy(() -> Actors.as(property, () -> accountability.create(new AccountabilityService.AccInput(emp1, today, null,
                List.of(pcs.get(1).id(), seats.get(0).id()))))).isInstanceOf(Errors.RuleViolation.class);

        // ICS for two chairs: charged to expense; voided: reversed; issued again: charged again
        var ics = Actors.as(property, () -> accountability.create(new AccountabilityService.AccInput(emp1, today, null, List.of(seats.get(0).id(), seats.get(1).id()))));
        Actors.as(property, () -> accountability.issue(ics.id()));
        assertThat(gl(SEMI_EXPENSE, officeA)).isEqualByComparingTo("8000.00");
        assertThat(gl(semiAccount, officeA)).isEqualByComparingTo("4000.00");
        var voided = Actors.as(property, () -> accountability.voidIssued(ics.id(), "Wrong employee"));
        assertThat(voided.status()).isEqualTo("VOIDED");
        assertThat(gl(SEMI_EXPENSE, officeA)).isEqualByComparingTo("0");
        assertThat(Actors.as(property, () -> register.get(seats.get(0).id())).status()).isEqualTo("IN_STORAGE");
        var ics2 = Actors.as(property, () -> accountability.create(new AccountabilityService.AccInput(emp1, today, null, List.of(seats.get(0).id(), seats.get(1).id()))));
        Actors.as(property, () -> accountability.issue(ics2.id()));
        assertThat(gl(SEMI_EXPENSE, officeA)).isEqualByComparingTo("8000.00");

        // the laptop goes to an employee of another office: new PAR, cost moves between offices
        var t = Actors.as(property, () -> transfers.create(new TransferService.TransferInput("TRANSFER", emp1, emp2, null, today, "Reassigned to the branch",
                List.of(new TransferService.LineInput(pcs.get(0).id(), "Good")))));
        Actors.as(property, () -> transfers.submit(t.id()));
        assertThatThrownBy(() -> wf.approve(Fa.TRANSFER_WORKFLOW, t.id(), property)).isInstanceOf(RuntimeException.class); // preparer, and no permission
        wf.approve(Fa.TRANSFER_WORKFLOW, t.id(), propertyApprover);
        var done = Actors.as(property, () -> transfers.list(null)).stream().filter(x -> x.id().equals(t.id())).findFirst().orElseThrow();
        assertThat(done.status()).isEqualTo("APPROVED");
        assertThat(done.newAccountabilityNo()).startsWith("PAR-OPERATING-");
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("60000.00");
        assertThat(gl(ppeAccount, officeB)).isEqualByComparingTo("60000.00");
        assertThat(Actors.as(property, () -> accountability.get(par.id())).status()).isEqualTo("CLOSED");
        var laptop = Actors.as(property, () -> register.get(pcs.get(0).id()));
        assertThat(laptop.custodianName()).isEqualTo("Employee Two " + sfx);
        assertThat(laptop.orgUnitCode()).isEqualTo("FB" + sfx);

        // the property card and the employees' accountability
        var card = Actors.as(property, () -> reports.card(pcs.get(0).id()));
        assertThat(card.lines()).extracting(FaReports.CardLine::event).containsExactly("ACQUIRED", "ISSUED", "TRANSFERRED", "ISSUED");
        var one = Actors.as(property, () -> reports.employee(emp1, today));
        assertThat(one.held()).extracting(FaReports.EmployeeItem::docNo).containsOnly(Actors.as(property, () -> accountability.get(ics2.id())).docNo());
        assertThat(one.heldCost()).isEqualByComparingTo("8000.00");
        assertThat(one.history()).extracting(FaReports.EmployeeItem::propertyNo).containsExactly(pcs.get(0).propertyNo());
        assertThat(Actors.as(property, () -> reports.employee(emp2, today)).held()).hasSize(1);
        assertThat(Actors.as(property, () -> reports.underWarranty(today))).extracting(RegisterService.AssetView::propertyNo).contains(pcs.get(0).propertyNo());
    }

    @Test
    void openingPropertyIsDepreciatedThenDisposed() {
        // a printer bought 12 months ago, before the system: 24,000, 5% residual, 60 months → 380.00 a month
        var bought = today.minusMonths(12).withDayOfMonth(10);
        var printer = Actors.as(property, () -> register.registerOpening(new RegisterService.OpeningInput(ppeClass, "Network printer " + sfx, "Model X", "PR-9",
                "unit", new BigDecimal("24000.00"), bought, null, null, "OPERATING", officeA, "Records room", supplier, "Opening count 2025")));
        assertThat(printer.status()).isEqualTo("PENDING");
        wf.approve(Fa.REGISTER_WORKFLOW, printer.id(), propertyApprover);
        var registered = Actors.as(property, () -> register.get(printer.id()));
        assertThat(registered.status()).isEqualTo("IN_STORAGE");
        assertThat(registered.propertyNo()).isNotNull();

        // this month's run catches up 12 months: from the month after purchase to this one
        var month = YearMonth.from(today).toString();
        var run = Actors.as(property, () -> depreciation.prepare(month));
        var line = run.lines().stream().filter(l -> l.propertyNo().equals(registered.propertyNo())).findFirst().orElseThrow();
        assertThat(line.months()).isEqualTo(12);
        assertThat(line.amount()).isEqualByComparingTo("4560.00");
        assertThatThrownBy(() -> Actors.as(property, () -> depreciation.prepare(month))).isInstanceOf(Errors.Conflict.class); // one run at a time
        Actors.as(property, () -> depreciation.submit(run.id()));
        wf.approve(Fa.DEPRECIATION_WORKFLOW, run.id(), chief);
        assertThat(Actors.as(property, () -> depreciation.get(run.id())).status()).isEqualTo("POSTED");
        assertThat(gl(DEP_EXPENSE, officeA)).isEqualByComparingTo("4560.00");
        assertThat(gl(ACCUM, officeA)).isEqualByComparingTo("-4560.00");
        assertThat(Actors.as(property, () -> register.get(printer.id())).bookValue()).isEqualByComparingTo("19440.00");
        assertThatThrownBy(() -> Actors.as(property, () -> depreciation.prepare(month))).isInstanceOf(Errors.Conflict.class); // not twice
        var lapsing = Actors.as(property, () -> depreciation.lapsing(ppeClass, null, null, null, null));
        assertThat(lapsing.rows()).hasSize(1);
        assertThat(lapsing.rows().get(0).remainingMonths()).isEqualTo(48);
        assertThat(lapsing.rows().get(0).monthly()).isEqualByComparingTo("380.00");

        // found unserviceable, sold at public auction for 5,000: loss of 14,440
        Actors.as(property, () -> register.changeStatus(printer.id(), "UNSERVICEABLE", "IIRUP 2026-01: beyond economical repair"));
        assertThatThrownBy(() -> Actors.as(property, () -> disposals.create(new DisposalService.DisposalInput("DESTRUCTION", today, "Destroy",
                List.of(new DisposalService.LineInput(printer.id(), new BigDecimal("100.00"))))))).isInstanceOf(Errors.RuleViolation.class); // no proceeds by destruction
        var d = Actors.as(property, () -> disposals.create(new DisposalService.DisposalInput("PUBLIC_AUCTION", today, "Disposal committee resolution 3",
                List.of(new DisposalService.LineInput(printer.id(), new BigDecimal("5000.00"))))));
        Actors.as(property, () -> disposals.submit(d.id()));
        wf.approve(Fa.DISPOSAL_WORKFLOW, d.id(), propertyApprover);
        var disposed = Actors.as(property, () -> disposals.list(null)).stream().filter(x -> x.id().equals(d.id())).findFirst().orElseThrow();
        assertThat(disposed.status()).isEqualTo("APPROVED");
        assertThat(disposed.lines().get(0).gainLoss()).isEqualByComparingTo("-14440.00");
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("-24000.00"); // its opening balance comes from the opening journal, not posted here
        assertThat(gl(ACCUM, officeA)).isEqualByComparingTo("0");
        assertThat(gl(PROCEEDS, officeA)).isEqualByComparingTo("5000.00");
        assertThat(gl(LOSS, officeA)).isEqualByComparingTo("14440.00");
        assertThat(Actors.as(property, () -> register.get(printer.id())).status()).isEqualTo("DISPOSED");
        assertThat(Actors.as(property, () -> reports.card(printer.id())).lines()).extracting(FaReports.CardLine::event)
                .containsExactly("ACQUIRED", "DEPRECIATED", "STATUS", "DISPOSED");
    }

    @Test
    void issuedPropertyIsReturnedBeforeItIsDisposed() {
        var iar = delivered();
        var laptops = registrable(iar, "Laptop");
        var pcs = Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(laptops.iarLineId(), ppeClass, officeA, null, null,
                units("SN-A"))));
        var par = Actors.as(property, () -> accountability.create(new AccountabilityService.AccInput(emp1, today, null, List.of(pcs.get(0).id()))));
        Actors.as(property, () -> accountability.issue(par.id()));
        assertThatThrownBy(() -> Actors.as(property, () -> disposals.create(new DisposalService.DisposalInput("DESTRUCTION", today, "Broken",
                List.of(new DisposalService.LineInput(pcs.get(0).id(), null)))))).isInstanceOf(Errors.Conflict.class);
        var ret = Actors.as(property, () -> transfers.create(new TransferService.TransferInput("RETURN", emp1, null, null, today, "Returned for disposal",
                List.of(new TransferService.LineInput(pcs.get(0).id(), "Unserviceable")))));
        Actors.as(property, () -> transfers.submit(ret.id()));
        wf.approve(Fa.TRANSFER_WORKFLOW, ret.id(), propertyApprover);
        var back = Actors.as(property, () -> register.get(pcs.get(0).id()));
        assertThat(back.status()).isEqualTo("IN_STORAGE");
        assertThat(back.custodianName()).isNull();
        assertThat(Actors.as(property, () -> accountability.get(par.id())).status()).isEqualTo("CLOSED");
        // destroyed without proceeds: the whole book value is a loss
        var d = Actors.as(property, () -> disposals.create(new DisposalService.DisposalInput("DESTRUCTION", today, "Burned in a fire",
                List.of(new DisposalService.LineInput(pcs.get(0).id(), null)))));
        Actors.as(property, () -> disposals.submit(d.id()));
        wf.approve(Fa.DISPOSAL_WORKFLOW, d.id(), propertyApprover);
        assertThat(gl(LOSS, officeA)).isEqualByComparingTo("60000.00");
        assertThat(gl(ppeAccount, officeA)).isEqualByComparingTo("60000.00"); // one laptop left of the two received
    }

    @Test
    void workflowsAndSettingKeysAreRegistered() {
        for (var t : List.of(Fa.CLASS_WORKFLOW, Fa.REGISTER_WORKFLOW, Fa.TRANSFER_WORKFLOW, Fa.DEPRECIATION_WORKFLOW, Fa.DISPOSAL_WORKFLOW)) {
            assertThat(jdbc.sql("SELECT COUNT(*) FROM wf.workflow_definition WHERE document_type = :t").param("t", t).query(Long.class).single()).isEqualTo(1);
        }
        for (var k : List.of(Fa.POLICY_KEY, Fa.MODES_KEY, Fa.THRESHOLD_KEY)) {
            assertThat(jdbc.sql("SELECT COUNT(*) FROM cfg.config_key WHERE config_key = :k").param("k", k).query(Long.class).single()).isEqualTo(1);
        }
    }

    /** SEC-XBRANCH-FA-01 (Inc 166, TOR 1.6): a branch property officer sees its own office's property only; another office's asset is not found. */
    @Test
    @org.junit.jupiter.api.Tag("TOR-1.6")
    void aBranchSeesItsOwnPropertyOnly() {
        var iar = delivered();
        var laptops = registrable(iar, "Laptop");
        var chairs = registrable(iar, "Office chair");
        var mine = Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(laptops.iarLineId(), ppeClass, officeA, null,
                null, units("SN-A1", "SN-A2"))));
        var theirs = Actors.as(property, () -> register.registerFromIar(new RegisterService.IarRegistration(chairs.iarLineId(), semiClass, officeB, null,
                null, units("SN-B1", "SN-B2", "SN-B3"))));
        var fx = new IdentityFixtures(ctx);
        var branch = fx.user("Office A Property Officer");
        fx.activeGrant(branch, "PROPERTY_OFFICER", ctx.getBean(ph.gov.pcso.fas.identity.OrgScopeResolver.class).idOf(officeA).orElseThrow(), true);
        assertThat(Actors.as(branch, () -> register.get(mine.get(0).id())).id()).isEqualTo(mine.get(0).id());
        assertThatThrownBy(() -> Actors.as(branch, () -> register.get(theirs.get(0).id()))).isInstanceOf(Errors.NotFound.class);
        var reports = ctx.getBean(FaReports.class);
        var listed = Actors.as(branch, () -> reports.masterList(null, null, null, null, sfx)).rows().stream().map(RegisterService.AssetView::id).toList();
        assertThat(listed).containsAll(mine.stream().map(RegisterService.AssetView::id).toList())
                .doesNotContainAnyElementsOf(theirs.stream().map(RegisterService.AssetView::id).toList());
        assertThat(Actors.as(property, () -> reports.masterList(null, null, null, null, sfx)).rows().stream().map(RegisterService.AssetView::id).toList())
                .containsAll(theirs.stream().map(RegisterService.AssetView::id).toList());
    }
}
