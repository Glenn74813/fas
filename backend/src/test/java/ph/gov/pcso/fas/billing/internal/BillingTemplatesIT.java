package ph.gov.pcso.fas.billing.internal;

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
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * TOR 16.1 on SQL Server: saved bill templates generating one-time bills and recurring schedules; recurring schedules
 * changed with a reason and their history, next dates and bills; penalties with fees, and amounts other than the
 * computed approved by another person before the bill is finalized. Customers, rates and fees are synthetic test data.
 */
@Tag("TOR-16.1")
class BillingTemplatesIT extends SqlServerIntegrationTest {

    static final String FEES = "4B-FEEIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    MasterService master;
    @Autowired
    BillService bills;
    @Autowired
    BillingStatements statements;
    @Autowired
    BillContentTemplates templates;
    @Autowired
    BillingRecurringChanges recurring;
    @Autowired
    BillingChargeAdjustments adjustments;
    @Autowired
    JdbcClient jdbc;

    long officer, supervisor;
    String sfx;
    UUID office, customer;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        officer = user(fx, "Billing Officer", "BILLING_OFFICER");
        supervisor = user(fx, "Billing Supervisor", "BILLING_SUPERVISOR");
        var chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        var controller = user(fx, "Controller", "CONTROLLER");
        var maker = user(fx, "Config Maker", "CONFIG_MAKER");
        var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var cfg = new ConfigTestSupport(ctx);
        wf = new WorkflowFixtures(ctx);
        synchronized (BillingIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", BillingIT.RECEIVABLE).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "BILLING", "RECEIVABLE", null, null, acct.account(controller, BillingIT.RECEIVABLE, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "REVENUE", null, "RENT", acct.account(controller, BillingIT.RENT, "INCOME", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "REVENUE", null, "PENALTY", acct.account(controller, BillingIT.PENALTY, "INCOME", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "REVENUE", null, "SHIPPING", acct.account(controller, BillingIT.SHIPPING, "INCOME", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "OUTPUT_TAX", null, null, acct.account(controller, BillingIT.VAT, "LIABILITY", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "CASH", null, null, acct.account(controller, BillingIT.CASH, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "ADVANCES", null, null, acct.account(controller, BillingIT.ADVANCES, "LIABILITY", null, true, false, null));
                cfg.approved(maker, checker, Bill.TAX_KEY, "[{\"code\":\"VAT\",\"name\":\"Synthetic VAT 12%\",\"rate\":0.12,\"inclusive\":false},"
                        + "{\"code\":\"VAT_INCL\",\"name\":\"Synthetic VAT 12% included\",\"rate\":0.12,\"inclusive\":true}]", AccountingFixtures.EPOCH);
                cfg.approved(maker, checker, Bill.SELLER_KEY, "{\"tin\":\"000-111-222-000\",\"name\":\"Synthetic Seller (test)\",\"address\":\"Test\",\"branchCode\":\"000\"}",
                        AccountingFixtures.EPOCH);
                cfg.approved(maker, checker, Bill.REALTIME_KEY, "true", AccountingFixtures.EPOCH);
                for (var s : List.of(new String[] {Bill.BILL_SERIES, "EB"}, new String[] {Bill.INVOICE_SERIES, "EI"}, new String[] {Bill.RECEIPT_SERIES, "ER"})) {
                    cfg.series(maker, checker, s[0], s[0], s[0], List.of("FUND"), s[1] + "-{FUND}-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
                }
                for (var kind : List.of("BILL", "E_INVOICE", "E_RECEIPT")) {
                    var t = Actors.as(officer, () -> master.requestTemplate(kind, "Test " + kind, new MasterService.Layout("Synthetic " + kind,
                            List.of("Test header"), List.of("Test footer"), List.of("TIN", "BARCODE"))));
                    wf.approve(Bill.TEMPLATE_WORKFLOW, t.id(), supervisor);
                }
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", FEES).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "BILLING", "REVENUE", null, "FEES", acct.account(controller, FEES, "INCOME", null, true, false, null));
            }
            var rule = ctx.getBean(ConfigLookup.class).effective(BillingStatements.PENALTY_KEY, today).filter(v -> v.versionId() != null);
            if (rule.isEmpty() || !rule.get().value().contains("NOTICE_FEE")) {
                // the same two percent a month after five days' grace, with a fixed notice fee and a collection charge of 1% (synthetic)
                cfg.approved(maker, checker, BillingStatements.PENALTY_KEY, "{\"ratePerMonth\":0.02,\"graceDays\":5,\"revenueCode\":\"PENALTY\",\"fees\":["
                        + "{\"code\":\"NOTICE_FEE\",\"name\":\"Demand letter fee\",\"revenueCode\":\"FEES\",\"amount\":250.00},"
                        + "{\"code\":\"COLLECTION\",\"name\":\"Collection charge\",\"revenueCode\":\"FEES\",\"rate\":0.01}]}",
                        rule.isEmpty() ? AccountingFixtures.EPOCH : today);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        office = new OrgFixtures(ctx).unit(chief, "BT" + sfx, AccountingFixtures.EPOCH);
        customer = Actors.as(officer, () -> master.saveCustomer(null, new MasterService.CustomerInput("T" + sfx, "Synthetic Lessee " + sfx, "123-456-789-000",
                "12 Test Street, Mandaluyong", "lessee" + sfx + "@example.test", "0917" + sfx, "CORPORATION", true))).id();
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private static BillService.LineInput line(String code, String desc, String price) {
        return new BillService.LineInput("ITEM", "PRINCIPAL", code, desc, BigDecimal.ONE, new BigDecimal(price), null, null);
    }

    private BillContentTemplates.ContentTemplateInput template(String name, UUID who) {
        return new BillContentTemplates.ContentTemplateInput(name, "Monthly rent of the canteen space (synthetic)", who, "OPERATING", office,
                "Canteen space rent " + sfx, "Ground-floor canteen space, about 40 square metres (synthetic).\n\nUnder lease LC-" + sfx + ".",
                "Pay at the Cash Division or by bank transfer (synthetic).", List.of(line("RENT", "Canteen space rent, 1 month", "12000.00")), 15);
    }

    /** TOR 16.1: a saved template, kept and retired by billing staff, generates one-time bills (to an internal customer too). */
    @Test
    void savedTemplatesGenerateBills() {
        var t = Actors.as(officer, () -> templates.create(template("Canteen rent " + sfx, null)));
        assertThat(t.status()).isEqualTo("ACTIVE");
        assertThat(t.amount()).isEqualByComparingTo("12000.00");
        assertThat(t.customerId()).isNull();
        assertThatThrownBy(() -> Actors.as(officer, () -> templates.create(template("Canteen rent " + sfx, null)))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(officer, () -> templates.create(new BillContentTemplates.ContentTemplateInput("Bad " + sfx, null, null, null, null,
                "x", null, null, List.of(line("NO_SUCH", "x", "1.00")), 0)))).isInstanceOf(Errors.RuleViolation.class);
        // a one-time bill straight from the template, and one through the bill form with the template named
        var bill = Actors.as(officer, () -> templates.draftBill(t.id(), new BillContentTemplates.ContentTemplateBill(today, customer, null, null)));
        assertThat(bill.contentTemplateName()).isEqualTo("Canteen rent " + sfx);
        assertThat(bill.narrative()).contains("\n\nUnder lease LC-" + sfx);
        assertThat(bill.collectionInstructions()).startsWith("Pay at the Cash Division");
        assertThat(bill.dueDate()).isEqualTo(today.plusDays(15));
        assertThat(bill.total()).isEqualByComparingTo("12000.00");
        var finalized = Actors.as(officer, () -> bills.finalizeBill(bill.id()));
        assertThat(finalized.status()).isEqualTo("FINALIZED");
        // an internal customer (a PCSO office billed for space) billed from the same template, end to end
        var internal = Actors.as(officer, () -> statements.internalCustomer(new BillingStatements.InternalInput("IT" + sfx, null, office)));
        var internalBill = Actors.as(officer, () -> bills.create(new BillService.BillInput(internal.id(), "OPERATING", office, today, today.plusDays(15),
                t.particulars(), t.lines(), null, null, null, t.narrative(), t.collectionInstructions(), t.id())));
        var issued = Actors.as(officer, () -> bills.finalizeBill(internalBill.id()));
        assertThat(issued.status()).isEqualTo("FINALIZED");
        assertThat(issued.customerNo()).isEqualTo("IT" + sfx);
        assertThat(Actors.as(officer, () -> templates.get(t.id())).timesUsed()).isEqualTo(2);
        // changed, then retired: no longer offered or used; kept for the bills made from it
        var changed = Actors.as(officer, () -> templates.update(t.id(), template("Canteen rent " + sfx, customer)));
        assertThat(changed.customerNo()).isEqualTo("T" + sfx);
        assertThat(changed.updatedBy()).isNotNull();
        assertThatThrownBy(() -> Actors.as(officer, () -> templates.retire(t.id(), " "))).isInstanceOf(Errors.RuleViolation.class);
        Actors.as(officer, () -> templates.retire(t.id(), "Lease ended (synthetic)"));
        assertThat(Actors.as(officer, () -> templates.list(false))).noneMatch(x -> x.id().equals(t.id()));
        assertThat(Actors.as(officer, () -> templates.list(true))).anyMatch(x -> x.id().equals(t.id()) && x.status().equals("RETIRED"));
        assertThatThrownBy(() -> Actors.as(officer, () -> templates.draftBill(t.id(), null))).isInstanceOf(Errors.RuleViolation.class);
        assertThat(Actors.as(officer, () -> bills.get(bill.id())).contentTemplateName()).isEqualTo("Canteen rent " + sfx);
    }

    /** TOR 16.1: a schedule made from a template is changed with a reason (before and after kept), previewed and lists its bills. */
    @Test
    void recurringSchedulesAreChangedWithTheirHistory() {
        var t = Actors.as(officer, () -> templates.create(template("Kiosk rent " + sfx, customer)));
        var first = today.minusMonths(1);
        var r = Actors.as(officer, () -> statements.createRecurring(new BillingStatements.RecurringInput(null, null, null, null, null, null, "MONTHLY", first,
                null, 10, true, null, t.id())));
        assertThat(r.contentTemplateName()).isEqualTo("Kiosk rent " + sfx);
        assertThat(r.customerNo()).isEqualTo("T" + sfx);
        assertThat(r.collectionInstructions()).startsWith("Pay at the Cash Division");
        assertThat(r.amountPerBill()).isEqualByComparingTo("12000.00");
        var g = Actors.as(officer, () -> statements.generateDue(today));
        assertThat(g.problems()).isEmpty();
        var raised = Actors.as(officer, () -> recurring.raised(r.id()));
        assertThat(raised).hasSize(2).allSatisfy(b -> assertThat(b.status()).isEqualTo("FINALIZED"));
        assertThat(Actors.as(officer, () -> bills.get(raised.getFirst().id())).collectionInstructions()).startsWith("Pay at the Cash Division");
        assertThat(Actors.as(officer, () -> bills.get(raised.getFirst().id())).contentTemplateName()).isEqualTo("Kiosk rent " + sfx);

        var lines = List.of(line("RENT", "Kiosk rent, 1 month (new rate)", "13200.00"));
        var end = today.plusMonths(6);
        var edit = new BillingRecurringChanges.RecurringEdit("Kiosk rent " + sfx, r.narrative(), "Pay at any PCSO branch cashier (synthetic).", lines, end, 15,
                false, null);
        assertThatThrownBy(() -> Actors.as(officer, () -> recurring.edit(r.id(), edit))).isInstanceOf(Errors.RuleViolation.class);
        var changed = Actors.as(officer, () -> recurring.edit(r.id(), new BillingRecurringChanges.RecurringEdit(edit.particulars(), edit.narrative(),
                edit.collectionInstructions(), lines, end, 15, false, "Rate escalation of 10% under the lease (synthetic)")));
        assertThat(changed.amountPerBill()).isEqualByComparingTo("13200.00");
        assertThat(changed.dueDays()).isEqualTo(15);
        assertThat(changed.autoFinalize()).isFalse();
        assertThat(changed.endDate()).isEqualTo(end);
        assertThat(changed.changes()).isEqualTo(1);
        var history = Actors.as(officer, () -> recurring.changes(r.id()));
        assertThat(history).singleElement().satisfies(c -> {
            assertThat(c.reason()).startsWith("Rate escalation");
            assertThat(c.changedBy()).isNotBlank();
            assertThat(c.before()).containsKeys("particulars", "collectionInstructions", "lines", "endDate", "dueDays", "autoFinalize")
                    .doesNotContainKey("narrative");
            assertThat(c.before().get("dueDays")).isEqualTo(10);
            assertThat(c.after().get("dueDays")).isEqualTo(15);
        });
        // nothing changed: refused; the last bill date cannot be before the next bill
        assertThatThrownBy(() -> Actors.as(officer, () -> recurring.edit(r.id(), new BillingRecurringChanges.RecurringEdit(edit.particulars(),
                edit.narrative(), edit.collectionInstructions(), lines, end, 15, false, "again")))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((DomainException) e).code()).isEqualTo("NO_CHANGE"));
        assertThatThrownBy(() -> Actors.as(officer, () -> recurring.edit(r.id(), new BillingRecurringChanges.RecurringEdit(edit.particulars(),
                edit.narrative(), null, lines, today.minusDays(1), 15, false, "end")))).isInstanceOf(Errors.RuleViolation.class);
        // the next dates stop at the end date; raised bills are not changed
        var preview = Actors.as(officer, () -> recurring.preview(r.id(), 12));
        assertThat(preview).isNotEmpty().allSatisfy(d -> {
            assertThat(d.billDate()).isAfter(today).isBeforeOrEqualTo(end);
            assertThat(d.dueDate()).isEqualTo(d.billDate().plusDays(15));
        });
        assertThat(preview.size()).isBetween(5, 7);
        assertThat(Actors.as(officer, () -> bills.get(raised.getFirst().id())).total()).isEqualByComparingTo("12000.00");
        // pausing is kept in the history too
        Actors.as(officer, () -> statements.setRecurringStatus(r.id(), "PAUSED", "Tenant on leave (synthetic)"));
        assertThat(Actors.as(officer, () -> recurring.changes(r.id()))).hasSize(2).first().satisfies(c -> {
            assertThat(c.reason()).isEqualTo("Tenant on leave (synthetic)");
            assertThat(c.after().get("status")).isEqualTo("PAUSED");
        });
        // the next bill is raised as a draft with the new lines and instructions
        Actors.as(officer, () -> statements.setRecurringStatus(r.id(), "ACTIVE", null));
        Actors.as(officer, () -> statements.generateDue(preview.getFirst().billDate()));
        var next = Actors.as(officer, () -> recurring.raised(r.id())).getFirst();
        assertThat(next.status()).isEqualTo("DRAFT");
        assertThat(next.total()).isEqualByComparingTo("13200.00");
        assertThat(Actors.as(officer, () -> bills.get(next.id())).collectionInstructions()).isEqualTo("Pay at any PCSO branch cashier (synthetic).");
    }

    private BillService.BillView overdue(String amount) {
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, today.minusDays(70), today.minusDays(60),
                "Rent " + sfx, List.of(line("RENT", "Rent", amount)))));
        return Actors.as(officer, () -> bills.finalizeBill(draft.id()));
    }

    /** TOR 16.1: fees are billed with the penalty; an amount other than the computed is approved by another person before finalizing. */
    @Test
    void penaltiesAndFeesAdjustedOnlyWithAnotherPersonsApproval() {
        var late = overdue("10000.00");
        var p = Actors.as(officer, () -> statements.assessPenalties(today)).stream().filter(x -> x.billNo().equals(late.billNo())).findFirst().orElseThrow();
        assertThat(p.computed()).isEqualByComparingTo("400.00");
        assertThat(p.fees()).extracting(BillingStatements.FeeProposal::code).containsExactly("NOTICE_FEE", "COLLECTION");
        assertThat(p.fees().get(1).computed()).isEqualByComparingTo("100.00");
        // at the computed amounts: no approval needed
        var plain = Actors.as(officer, () -> statements.penaltyBill(late.id(), new BillingStatements.PenaltyBillInput(null, null, null,
                List.of(new BillingStatements.PenaltyChargeInput("NOTICE_FEE", null)))));
        assertThat(plain.chargeAdjustmentStatus()).isNull();
        assertThat(plain.lines()).hasSize(2).allSatisfy(l -> assertThat(l.component()).isEqualTo("PENALTY"));
        assertThat(plain.lines()).extracting(BillService.LineView::revenueCode).containsExactly("PENALTY", "FEES");
        assertThat(plain.total()).isEqualByComparingTo("650.00");
        assertThat(Actors.as(officer, () -> bills.finalizeBill(plain.id())).status()).isEqualTo("FINALIZED");
        // fees do not count as penalties already billed
        var again = Actors.as(officer, () -> statements.assessPenalties(today)).stream().filter(x -> x.billNo().equals(late.billNo())).findFirst().orElseThrow();
        assertThat(again.alreadyBilled()).isEqualByComparingTo("400.00");
        assertThatThrownBy(() -> Actors.as(officer, () -> statements.penaltyBill(late.id(), new BillingStatements.PenaltyBillInput(null, null, null,
                List.of(new BillingStatements.PenaltyChargeInput("NO_SUCH", null)))))).isInstanceOf(Errors.RuleViolation.class);

        // an officer who also holds the approver's role sets the amounts: the waived penalty and a reduced charge wait for another person
        var fx = new IdentityFixtures(ctx);
        var both = user(fx, "Billing Officer and Supervisor", "BILLING_OFFICER");
        fx.activeGrant(both, "BILLING_SUPERVISOR");
        var second = overdue("5000.00");
        var input = new BillingStatements.PenaltyBillInput(BigDecimal.ZERO, null, null, List.of(new BillingStatements.PenaltyChargeInput("NOTICE_FEE", null),
                new BillingStatements.PenaltyChargeInput("COLLECTION", new BigDecimal("20.00"))));
        assertThatThrownBy(() -> Actors.as(both, () -> statements.penaltyBill(second.id(), input))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((DomainException) e).code()).isEqualTo("REASON_REQUIRED"));
        var adjusted = Actors.as(both, () -> statements.penaltyBill(second.id(), new BillingStatements.PenaltyBillInput(BigDecimal.ZERO,
                "First delay, account otherwise current (synthetic)", null, input.fees())));
        assertThat(adjusted.chargeAdjustmentStatus()).isEqualTo("PENDING");
        assertThat(adjusted.total()).isEqualByComparingTo("270.00");
        assertThat(adjusted.lines()).hasSize(2);
        assertThatThrownBy(() -> Actors.as(both, () -> bills.finalizeBill(adjusted.id()))).isInstanceOf(Errors.Conflict.class)
                .satisfies(e -> assertThat(((DomainException) e).code()).isEqualTo("ADJUSTMENT_NOT_APPROVED"));
        var a = Actors.as(both, () -> adjustments.forBill(adjusted.id()));
        assertThat(a.computed()).isEqualByComparingTo("500.00");
        assertThat(a.proposed()).isEqualByComparingTo("270.00");
        assertThat(a.charges()).extracting(BillingChargeAdjustments.ChargeAdjustmentLine::code).containsExactly("PENALTY", "NOTICE_FEE", "COLLECTION");
        assertThat(a.requestedBy()).isEqualTo("Billing Officer and Supervisor");
        // the officer cannot approve their own adjustment; a billing officer without the permission cannot either
        assertThatThrownBy(() -> wf.approve(BillingChargeAdjustments.WORKFLOW, a.id(), both)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> wf.approve(BillingChargeAdjustments.WORKFLOW, a.id(), officer)).isInstanceOf(RuntimeException.class);
        wf.approve(BillingChargeAdjustments.WORKFLOW, a.id(), supervisor);
        var decided = Actors.as(both, () -> adjustments.forBill(adjusted.id()));
        assertThat(decided.status()).isEqualTo("APPROVED");
        assertThat(decided.decidedBy()).isEqualTo("Billing Supervisor");
        assertThat(decided.decidedAt()).isNotNull();
        assertThat(Actors.as(both, () -> adjustments.list("APPROVED"))).anyMatch(x -> x.id().equals(a.id()));
        assertThat(Actors.as(both, () -> bills.finalizeBill(adjusted.id())).status()).isEqualTo("FINALIZED");

        // a rejected adjustment keeps the bill from being finalized
        var third = overdue("3000.00");
        var rejected = Actors.as(officer, () -> statements.penaltyBill(third.id(), new BigDecimal("50.00"), "Goodwill (synthetic)", null));
        var r = Actors.as(officer, () -> adjustments.forBill(rejected.id()));
        wf.reject(BillingChargeAdjustments.WORKFLOW, r.id(), supervisor, "No basis for the reduction (synthetic)");
        assertThat(Actors.as(officer, () -> adjustments.forBill(rejected.id())).status()).isEqualTo("REJECTED");
        assertThatThrownBy(() -> Actors.as(officer, () -> bills.finalizeBill(rejected.id()))).isInstanceOf(Errors.Conflict.class);

        // CL-114: the rejected one is resubmitted at the computed amount: the draft is cancelled, a new penalty bill raised and linked
        assertThat(Actors.as(officer, () -> adjustments.forBill(rejected.id())).resubmittable()).isTrue();
        // the dialog's figures leave out the draft being replaced
        assertThat(Actors.as(officer, () -> statements.resubmitProposal(rejected.id())).computed()).isEqualByComparingTo(r.computed());
        var redone = Actors.as(officer, () -> statements.resubmitPenalty(rejected.id(), new BillingStatements.PenaltyBillInput(null, null, null, List.of())));
        assertThat(redone.chargeAdjustmentStatus()).isNull();
        assertThat(redone.total()).isEqualByComparingTo(Actors.as(officer, () -> adjustments.forBill(rejected.id())).computed());
        assertThat(Actors.as(officer, () -> bills.get(rejected.id())).status()).isEqualTo("CANCELLED");
        var linked = Actors.as(officer, () -> adjustments.forBill(rejected.id()));
        assertThat(linked.resubmittedBillId()).isEqualTo(redone.id());
        assertThat(linked.resubmittable()).isFalse();
        assertThatThrownBy(() -> Actors.as(officer, () -> statements.resubmitPenalty(rejected.id(), new BillingStatements.PenaltyBillInput(null, null, null,
                List.of())))).isInstanceOf(Errors.RuleViolation.class);
        assertThat(Actors.as(officer, () -> bills.finalizeBill(redone.id())).status()).isEqualTo("FINALIZED");

        // a pending adjustment is changed and resubmitted: its approval is withdrawn, the new amounts go to approval
        var fourth = overdue("2000.00");
        var pending = Actors.as(officer, () -> statements.penaltyBill(fourth.id(), new BigDecimal("10.00"), "Partial waiver (synthetic)", null));
        var w = Actors.as(officer, () -> adjustments.forBill(pending.id()));
        var again2 = Actors.as(officer, () -> statements.resubmitPenalty(pending.id(), new BillingStatements.PenaltyBillInput(new BigDecimal("15.00"),
                "Smaller waiver (synthetic)", null, List.of())));
        assertThat(Actors.as(officer, () -> adjustments.forBill(pending.id())).status()).isEqualTo("WITHDRAWN");
        assertThatThrownBy(() -> wf.openTask(BillingChargeAdjustments.WORKFLOW, w.id())).isInstanceOf(IllegalStateException.class);
        assertThat(again2.chargeAdjustmentStatus()).isEqualTo("PENDING");
    }
}
