package ph.gov.pcso.fas.procurement.internal;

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
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Procurement (TOR 24) on SQL Server: PR with lines charging two offices' budgets, pre-commitment on approval, canvass
 * and award, POs per supplier, commitment on PO approval, partial ordering, cancellation of the remainder and of a PO,
 * and the hard budget limit at approval. Offices, items, suppliers and amounts are synthetic test data.
 */
@Tag("TOR-24.1.1")
@Tag("TOR-24.1.3")
@Tag("TOR-24.1.7")
@Tag("TOR-24.2.1")
@Tag("TOR-24.2.5")
@Tag("TOR-24.2.9")
@Tag("TOR-24.2.10")
class ProcurementIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PurchaseRequestService requests;
    @Autowired
    CanvassService canvass;
    @Autowired
    PurchaseOrderService orders;
    @Autowired
    BudgetApi budget;
    @Autowired
    JdbcClient jdbc;

    long requisitioner, officer, approver, chief, controller, budgetOfficer, budgetApprover, supplierAdmin, supplierApprover, cfgMaker, cfgApprover;
    String sfx, expense;
    UUID officeA, officeB, s1, s2;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        requisitioner = user(fx, "Requisitioner", "REQUISITIONER");
        officer = user(fx, "Procurement Officer", "PROCUREMENT_OFFICER");
        approver = user(fx, "Procurement Approver", "PROCUREMENT_APPROVER");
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
        synchronized (ProcurementIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.config_version WHERE config_key = 'budget.control-mode' AND scope_ref = 'CHARITY' AND status = 'APPROVED'")
                    .query(Long.class).single() == 0) {
                cfg.approved(cfgMaker, cfgApprover, "budget.control-mode", "CHARITY", "HARD", AccountingFixtures.EPOCH);
            }
            for (var s : List.of("PURCHASE_REQUEST", "PURCHASE_ORDER")) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                    cfg.series(cfgMaker, cfgApprover, s, s, s, List.of("FUND"), (s.equals("PURCHASE_REQUEST") ? "PR" : "PO") + "-{FUND}-{YYYY}-{SEQ:5}",
                            AccountingFixtures.EPOCH);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        var org = new OrgFixtures(ctx);
        officeA = org.unit(chief, "PA" + sfx, AccountingFixtures.EPOCH);
        officeB = org.unit(chief, "PB" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5P" + sfx, "EXPENSE", null, true, false, null);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",CHARITY,PA" + sfx + "," + expense + ",10000.00\n"
                + today.getYear() + ",CHARITY,PB" + sfx + "," + expense + ",3000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "pb" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        var sup = new SupplierFixtures(ctx);
        s1 = sup.supplier(supplierAdmin, supplierApprover, "S1" + sfx, "First Supplier " + sfx, "1" + String.format("%08d", Long.parseLong(sfx)) + "00000",
                null, null);
        s2 = sup.supplier(supplierAdmin, supplierApprover, "S2" + sfx, "Second Supplier " + sfx, "2" + String.format("%08d", Long.parseLong(sfx)) + "00000",
                null, null);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private BudgetApi.Availability avail(UUID office) {
        return budget.availability("CHARITY", office, expense, today);
    }

    private PurchaseRequestService.PrView approvedPr(List<PurchaseRequestService.LineInput> lines) {
        var pr = Actors.as(requisitioner, () -> requests.save(null, new PurchaseRequestService.PrInput("CHARITY", officeA, null, "Office supplies " + sfx,
                today.plusDays(30), lines)));
        var submitted = Actors.as(requisitioner, () -> requests.submit(pr.id(), null));
        assertThat(submitted.prNo()).startsWith("PR-CHARITY-");
        new WorkflowFixtures(ctx).approve(PurchaseRequestService.WORKFLOW, pr.id(), approver);
        return Actors.as(requisitioner, () -> requests.get(pr.id()));
    }

    /** The ballpen is a standard item of the item master (TOR 22.3.2), counted in boxes. */
    private void catalogued(String code, String unit) {
        var fx = new IdentityFixtures(ctx);
        var supply = fx.user("Supply Officer");
        fx.activeGrant(supply, "SUPPLY_OFFICER");
        var inv = new ph.gov.pcso.fas.inventory.internal.InvTestSupport(ctx);
        inv.category(supply, "PC" + sfx, "FIFO");
        inv.item(supply, code, "PC" + sfx, unit);
    }

    /** TOR 22.3.2: a request line's item code must be a standard code, in its unit of measure. */
    @Test
    @Tag("TOR-22.3.2")
    void itemCodesComeFromTheItemMaster() {
        catalogued("PEN" + sfx, "box");
        var found = Actors.as(requisitioner, () -> requests.items("pen" + sfx));
        assertThat(found).singleElement().satisfies(i -> {
            assertThat(i.code()).isEqualTo("PEN" + sfx);
            assertThat(i.unit()).isEqualTo("box");
            assertThat(i.stocked()).isTrue();
        });
        java.util.function.Function<PurchaseRequestService.LineInput, Throwable> refused = line -> org.assertj.core.api.Assertions.catchThrowable(() ->
                Actors.as(requisitioner, () -> requests.save(null, new PurchaseRequestService.PrInput("OPERATING", officeA, null, "Supplies", null, List.of(line)))));
        var unknown = refused.apply(new PurchaseRequestService.LineInput(officeA, expense, "NOPE" + sfx, "Something", "piece", BigDecimal.ONE, BigDecimal.TEN));
        assertThat(((Errors.RuleViolation) unknown).violations()).extracting(v -> v.code()).contains("UNKNOWN_ITEM");
        var wrongUnit = refused.apply(new PurchaseRequestService.LineInput(officeA, expense, "pen" + sfx, "Ballpen", "piece", BigDecimal.ONE, BigDecimal.TEN));
        assertThat(((Errors.RuleViolation) wrongUnit).violations()).extracting(v -> v.code()).contains("ITEM_UNIT");
        // a code typed in lower case is kept as the standard code
        var ok = Actors.as(requisitioner, () -> requests.save(null, new PurchaseRequestService.PrInput("OPERATING", officeA, null, "Supplies", null,
                List.of(new PurchaseRequestService.LineInput(officeA, expense, "pen" + sfx, "Ballpen", "BOX", BigDecimal.ONE, BigDecimal.TEN)))));
        assertThat(ok.lines().get(0).itemCode()).isEqualTo("PEN" + sfx);
    }

    @Autowired
    FrameworkService frameworks;

    /** MP 12.2-05: an approved framework agreement is called off at its price, within its item maximum and ceiling. */
    @Test
    @Tag("MP-12.2-05")
    void callOffsFollowTheFrameworkAgreement() {
        catalogued("PEN" + sfx, "box");
        var fa = Actors.as(officer, () -> frameworks.create(new FrameworkService.AgreementInput("FA-" + sfx, "Office supplies " + sfx, s1, today.minusDays(1),
                today.plusDays(30), new BigDecimal("6000.00"), List.of(new FrameworkService.ItemInput("pen" + sfx, "Ballpen, black", "box",
                        new BigDecimal("45.00"), new BigDecimal("150"))))));
        assertThat(fa.status()).isEqualTo("DRAFT");
        var item = fa.items().get(0).id();
        var pr1 = approvedPr(List.of(new PurchaseRequestService.LineInput(officeA, expense, "PEN" + sfx, "Ballpen", "box", new BigDecimal("100"),
                new BigDecimal("40.00"))));
        // not before approval
        assertThatThrownBy(() -> Actors.as(officer, () -> frameworks.callOff(fa.id(), item, pr1.lines().get(0).id())))
                .hasFieldOrPropertyWithValue("code", "FRAMEWORK_NOT_IN_FORCE");
        Actors.as(officer, () -> frameworks.submit(fa.id()));
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(FrameworkService.WORKFLOW, fa.id(), officer)).isInstanceOf(Errors.SodViolation.class);
        new WorkflowFixtures(ctx).approve(FrameworkService.WORKFLOW, fa.id(), approver);

        var after = Actors.as(officer, () -> frameworks.callOff(fa.id(), item, pr1.lines().get(0).id()));
        assertThat(after.status()).isEqualTo("ACTIVE");
        assertThat(after.calledOff()).isEqualByComparingTo("4500.00");
        assertThat(after.remaining()).isEqualByComparingTo("1500.00");
        assertThat(after.items().get(0).calledQuantity()).isEqualByComparingTo("100");
        var line = Actors.as(officer, () -> canvass.summary(pr1.id())).lines().get(0);
        assertThat(line.awardedSupplierCode()).isEqualTo("S1" + sfx);
        assertThat(line.awardedPrice()).isEqualByComparingTo("45.00");
        assertThat(line.awardReason()).contains("FA-" + sfx);
        // the PO follows the award at the agreed price
        var po = Actors.as(officer, () -> orders.generate(List.of(pr1.id()), new PurchaseOrderService.Terms(today.plusDays(7), null, null))).get(0);
        assertThat(po.lines().get(0).unitPrice()).isEqualByComparingTo("45.00");

        // past the item's maximum, then past the ceiling, and an uncoded line
        var pr2 = approvedPr(List.of(new PurchaseRequestService.LineInput(officeA, expense, "PEN" + sfx, "Ballpen", "box", new BigDecimal("60"),
                new BigDecimal("40.00")), new PurchaseRequestService.LineInput(officeA, expense, "PEN" + sfx, "Ballpen", "box", new BigDecimal("40"),
                new BigDecimal("40.00")), new PurchaseRequestService.LineInput(officeA, expense, null, "Pencils", "box", new BigDecimal("1"),
                new BigDecimal("40.00"))));
        assertThatThrownBy(() -> Actors.as(officer, () -> frameworks.callOff(fa.id(), item, pr2.lines().get(0).id())))
                .hasFieldOrPropertyWithValue("code", "ABOVE_MAX_QUANTITY");
        assertThatThrownBy(() -> Actors.as(officer, () -> frameworks.callOff(fa.id(), item, pr2.lines().get(1).id())))
                .hasFieldOrPropertyWithValue("code", "ABOVE_CEILING");
        assertThatThrownBy(() -> Actors.as(officer, () -> frameworks.callOff(fa.id(), item, pr2.lines().get(2).id())))
                .hasFieldOrPropertyWithValue("code", "ITEM_MISMATCH");
        // ended early: no more call-offs
        Actors.as(officer, () -> frameworks.terminate(fa.id(), "Supplier default (synthetic)"));
        assertThatThrownBy(() -> Actors.as(officer, () -> frameworks.callOff(fa.id(), item, pr2.lines().get(1).id())))
                .hasFieldOrPropertyWithValue("code", "FRAMEWORK_NOT_IN_FORCE");
        assertThat(Actors.as(requisitioner, () -> frameworks.list())).anyMatch(a -> a.reference().equals("FA-" + sfx) && a.status().equals("TERMINATED"));
    }

    @Test
    void prPreCommitsPoCommitsAndCancellationsRelease() {
        catalogued("PEN" + sfx, "box");
        // line 1 charges office A (100 x 50 = 5,000), line 2 office B (10 x 200 = 2,000): bulk PR across offices
        var pr = approvedPr(List.of(new PurchaseRequestService.LineInput(officeA, expense, "PEN" + sfx, "Ballpen, black", "box", new BigDecimal("100"),
                new BigDecimal("50.00")), new PurchaseRequestService.LineInput(officeB, expense, null, "Bond paper A4", "ream", new BigDecimal("10"),
                new BigDecimal("200.00"))));
        assertThat(pr.status()).isEqualTo("APPROVED");
        assertThat(avail(officeA).preCommitment()).isEqualByComparingTo("5000.00");
        assertThat(avail(officeB).available()).isEqualByComparingTo("1000.00");
        var l1 = pr.lines().get(0).id();
        var l2 = pr.lines().get(1).id();

        // canvass: the system ranks, a person awards; a non-lowest award needs a reason
        Actors.as(officer, () -> canvass.quote(l1, new CanvassService.QuoteInput(s1, new BigDecimal("48.00"), 3, null)));
        Actors.as(officer, () -> canvass.quote(l1, new CanvassService.QuoteInput(s2, new BigDecimal("45.00"), 20, null)));
        Actors.as(officer, () -> canvass.quote(l2, new CanvassService.QuoteInput(s1, new BigDecimal("210.00"), null, null)));
        var summary = Actors.as(officer, () -> canvass.quote(l2, new CanvassService.QuoteInput(s2, new BigDecimal("190.00"), null, null)));
        assertThat(summary.lines().get(0).quotes()).extracting(q -> q.unitPrice().setScale(2).toPlainString()).containsExactly("45.00", "48.00");
        assertThatThrownBy(() -> Actors.as(officer, () -> canvass.award(l1, s1, null))).isInstanceOf(Errors.RuleViolation.class)
                .hasFieldOrPropertyWithValue("code", "REASON_REQUIRED");
        Actors.as(officer, () -> canvass.award(l1, s1, "Needed within the week; the lowest bidder delivers in 20 days"));
        Actors.as(officer, () -> canvass.award(l2, s2, null));
        assertThat(Actors.as(officer, () -> canvass.lowest("PEN" + sfx, 1))).singleElement()
                .satisfies(r -> assertThat(r.unitPrice()).isEqualByComparingTo("45.00"));

        // one draft PO per awarded supplier
        var terms = new PurchaseOrderService.Terms(today.plusDays(7), "Head office", "30 days");
        var drafts = Actors.as(officer, () -> orders.generate(List.of(pr.id()), terms));
        assertThat(drafts).hasSize(2);
        var poS1 = drafts.stream().filter(p -> p.supplierCode().equals("S1" + sfx)).findFirst().orElseThrow();
        var poS2 = drafts.stream().filter(p -> p.supplierCode().equals("S2" + sfx)).findFirst().orElseThrow();
        assertThat(poS1.totalAmount()).isEqualByComparingTo("4800.00");

        // approval releases the 5,000 pre-commitment and commits the 4,800 ordered
        Actors.as(officer, () -> orders.submit(poS1.id(), null));
        new WorkflowFixtures(ctx).approve(PurchaseOrderService.WORKFLOW, poS1.id(), approver);
        var a = avail(officeA);
        assertThat(a.preCommitment()).isZero();
        assertThat(a.commitment()).isEqualByComparingTo("4800.00");
        assertThat(a.available()).isEqualByComparingTo("5200.00");

        // a partial order of line 2: 6 of 10 reams
        Actors.as(officer, () -> orders.discard(poS2.id(), "ordering part only"));
        var partial = Actors.as(officer, () -> orders.create(new PurchaseOrderService.PoInput(s2, null, terms,
                List.of(new PurchaseOrderService.LineInput(l2, new BigDecimal("6"))))));
        Actors.as(officer, () -> orders.submit(partial.id(), null));
        assertThatThrownBy(() -> Actors.as(officer, () -> orders.create(new PurchaseOrderService.PoInput(s2, null, terms,
                List.of(new PurchaseOrderService.LineInput(l2, new BigDecimal("5"))))))).isInstanceOf(Errors.RuleViolation.class);
        new WorkflowFixtures(ctx).approve(PurchaseOrderService.WORKFLOW, partial.id(), approver);
        var b = avail(officeB);
        assertThat(b.commitment()).isEqualByComparingTo("1140.00");
        assertThat(b.preCommitment()).isEqualByComparingTo("800.00");
        assertThat(Actors.as(requisitioner, () -> requests.get(pr.id())).status()).isEqualTo("APPROVED");

        // the approver cancels the 4 reams left; the PR is complete and their pre-commitment is released
        var done = Actors.as(approver, () -> requests.cancel(pr.id(), "The rest is no longer needed"));
        assertThat(done.status()).isEqualTo("COMPLETED");
        assertThat(avail(officeB).preCommitment()).isZero();

        // an approved, undelivered PO is cancelled only with approval; its commitment is released
        Actors.as(officer, () -> orders.requestCancel(partial.id(), "Supplier cannot deliver"));
        new WorkflowFixtures(ctx).approve(PurchaseOrderService.CANCEL_WORKFLOW, partial.id(), approver);
        assertThat(avail(officeB).available()).isEqualByComparingTo("3000.00");
        assertThat(Actors.as(officer, () -> orders.get(partial.id())).status()).isEqualTo("CANCELLED");
        assertThat(Actors.as(officer, () -> orders.list("APPROVED"))).extracting(PurchaseOrderService.PoView::id).contains(poS1.id());
    }

    @Test
    void aRejectedPoReturnsItsQuantityToTheStillOpenPr() {
        var pr = approvedPr(List.of(new PurchaseRequestService.LineInput(officeA, expense, null, "Toner", "unit", new BigDecimal("10"), new BigDecimal("200.00"))));
        var line = pr.lines().get(0).id();
        Actors.as(officer, () -> canvass.quote(line, new CanvassService.QuoteInput(s1, new BigDecimal("190.00"), null, null)));
        Actors.as(officer, () -> canvass.award(line, s1, null));
        var terms = new PurchaseOrderService.Terms(today.plusDays(7), null, null);
        var first = Actors.as(officer, () -> orders.create(new PurchaseOrderService.PoInput(s1, null, terms, List.of(new PurchaseOrderService.LineInput(line,
                new BigDecimal("6"))))));
        var second = Actors.as(officer, () -> orders.create(new PurchaseOrderService.PoInput(s1, null, terms, List.of(new PurchaseOrderService.LineInput(line,
                new BigDecimal("4"))))));
        Actors.as(officer, () -> orders.submit(first.id(), null));
        Actors.as(officer, () -> orders.submit(second.id(), null));
        new WorkflowFixtures(ctx).approve(PurchaseOrderService.WORKFLOW, first.id(), approver);
        // everything is reserved, but the second PO may still be rejected: the PR stays open
        assertThat(Actors.as(requisitioner, () -> requests.get(pr.id())).status()).isEqualTo("APPROVED");
        new WorkflowFixtures(ctx).reject(PurchaseOrderService.WORKFLOW, second.id(), approver, "Price no longer valid");
        var after = Actors.as(requisitioner, () -> requests.get(pr.id()));
        assertThat(after.lines().get(0).remaining()).isEqualByComparingTo("4");
        assertThat(after.lines().get(0).preCommitted()).isEqualByComparingTo("800.00");
        assertThat(avail(officeA).preCommitment()).isEqualByComparingTo("800.00");
        assertThat(Actors.as(approver, () -> requests.cancel(pr.id(), "Rest not needed")).status()).isEqualTo("COMPLETED");
        assertThat(avail(officeA).preCommitment()).isZero();
        assertThat(avail(officeA).commitment()).isEqualByComparingTo("1140.00");
    }

    @Test
    void settingKeysExistForTheCode() {
        assertThat(jdbc.sql("SELECT COUNT(*) FROM cfg.config_key WHERE config_key = :k").param("k", PrCategories.KEY).query(Long.class).single())
                .isEqualTo(1);
        assertThat(Actors.as(requisitioner, () -> requests.categories())).isNotNull();
    }

    @Test
    void hardBudgetLimitStopsApprovalAndOnlyThePreparerEditsADraft() {
        var pr = Actors.as(requisitioner, () -> requests.save(null, new PurchaseRequestService.PrInput("CHARITY", officeA, null, "Furniture " + sfx, null,
                List.of(new PurchaseRequestService.LineInput(officeB, expense, null, "Office chair", "unit", new BigDecimal("20"), new BigDecimal("200.00"))))));
        assertThat(Actors.as(requisitioner, () -> requests.budgetCheck(pr.id()))).singleElement().satisfies(c -> {
            assertThat(c.exceeds()).isTrue();
            assertThat(c.controlMode()).isEqualTo("HARD");
        });
        assertThatThrownBy(() -> Actors.as(officer, () -> requests.save(pr.id(), new PurchaseRequestService.PrInput("CHARITY", officeA, null, "x", null,
                List.of())))).isInstanceOf(Errors.Forbidden.class);
        Actors.as(requisitioner, () -> requests.submit(pr.id(), null));
        assertThatThrownBy(() -> new WorkflowFixtures(ctx).approve(PurchaseRequestService.WORKFLOW, pr.id(), approver))
                .hasMessageContaining("hard-controlled");
        assertThat(Actors.as(requisitioner, () -> requests.get(pr.id())).status()).isEqualTo("PENDING");
        assertThat(avail(officeB).preCommitment()).isZero();

        var file = Actors.as(requisitioner, () -> {
            try {
                return requests.attach(pr.id(), "quotation.txt", new ByteArrayInputStream("Synthetic quotation".getBytes(StandardCharsets.UTF_8)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(Actors.as(requisitioner, () -> requests.get(pr.id())).attachments()).extracting(ProcAttachments.FileView::id).containsExactly(file.id());
    }

    /** SEC-XBRANCH-PROC-01 (Inc 166, TOR 1.6): a branch requisitioner lists and opens its own office's requests only, and cannot raise one for another office. */
    @Test
    @org.junit.jupiter.api.Tag("TOR-1.6")
    void aBranchSeesAndRaisesItsOwnPurchaseRequestsOnly() {
        catalogued("PEN" + sfx, "box");
        java.util.function.Function<UUID, PurchaseRequestService.PrInput> input = office -> new PurchaseRequestService.PrInput("CHARITY", office, null,
                "Branch scope " + sfx, today.plusDays(30),
                List.of(new PurchaseRequestService.LineInput(office, expense, "PEN" + sfx, "Ballpen", "box", BigDecimal.ONE, BigDecimal.TEN)));
        var mine = Actors.as(requisitioner, () -> requests.save(null, input.apply(officeA)));
        var theirs = Actors.as(requisitioner, () -> requests.save(null, input.apply(officeB)));
        var fx = new IdentityFixtures(ctx);
        var branch = fx.user("Office A Requisitioner");
        fx.activeGrant(branch, "REQUISITIONER", ctx.getBean(ph.gov.pcso.fas.identity.OrgScopeResolver.class).idOf(officeA).orElseThrow(), true);
        assertThat(Actors.as(branch, () -> requests.list(null, today.minusDays(1), today.plusDays(1)))).extracting(PurchaseRequestService.PrView::id)
                .contains(mine.id()).doesNotContain(theirs.id());
        assertThat(Actors.as(requisitioner, () -> requests.list(null, today.minusDays(1), today.plusDays(1)))).extracting(PurchaseRequestService.PrView::id)
                .contains(mine.id(), theirs.id());
        assertThatThrownBy(() -> Actors.as(branch, () -> requests.get(theirs.id()))).isInstanceOf(Errors.NotFound.class);
        assertThatThrownBy(() -> Actors.as(branch, () -> requests.save(null, input.apply(officeB)))).isInstanceOf(Errors.Forbidden.class);
        assertThat(Actors.as(branch, () -> requests.save(null, input.apply(officeA))).id()).isNotNull();
    }
}
