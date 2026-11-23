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
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.billing.BillingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Billing and e-invoicing (TOR 26) on SQL Server: bills with taxes and discounts, payments applied by priority with
 * advances, e-receipts and e-invoices with gap-free numbers, voids preserving numbers, cash sales, other modules'
 * bills, the BIR EIS queue through the test simulator, and the customer reports. Customers, rates and accounts are
 * synthetic test data, not PCSO's or BIR's.
 */
@Tag("TOR-26.1.1")
@Tag("TOR-26.2.1")
@Tag("TOR-26.3.3")
@Tag("TOR-26.4.1")
class BillingIT extends SqlServerIntegrationTest {

    static final String RECEIVABLE = "1B-RECIT";
    static final String RENT = "4B-RENTIT";
    static final String PENALTY = "4B-PENIT";
    static final String SHIPPING = "4B-SHPIT";
    static final String VAT = "2B-VATIT";
    static final String CASH = "1B-CASHIT";
    static final String ADVANCES = "2B-ADVIT";

    @Autowired
    ApplicationContext ctx;
    @Autowired
    MasterService master;
    @Autowired
    BillService bills;
    @Autowired
    PaymentService payments;
    @Autowired
    BillingReports reports;
    @Autowired
    EisService eis;
    @Autowired
    BillingApi api;
    @Autowired
    SimulatedEisTransport simulator;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    BillingStatements statements;

    long officer, supervisor, maker, checker;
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
        maker = user(fx, "Config Maker", "CONFIG_MAKER");
        checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var cfg = new ConfigTestSupport(ctx);
        wf = new WorkflowFixtures(ctx);
        synchronized (BillingIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", RECEIVABLE).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "BILLING", "RECEIVABLE", null, null, acct.account(controller, RECEIVABLE, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "REVENUE", null, "RENT", acct.account(controller, RENT, "INCOME", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "REVENUE", null, "PENALTY", acct.account(controller, PENALTY, "INCOME", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "REVENUE", null, "SHIPPING", acct.account(controller, SHIPPING, "INCOME", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "OUTPUT_TAX", null, null, acct.account(controller, VAT, "LIABILITY", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "CASH", null, null, acct.account(controller, CASH, "ASSET", null, true, false, null));
                acct.rule(chief, controller, "BILLING", "ADVANCES", null, null, acct.account(controller, ADVANCES, "LIABILITY", null, true, false, null));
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
            if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(BillingStatements.PENALTY_KEY, today).isEmpty()) {
                // two percent of the unpaid principal a month after five days' grace (synthetic test rule)
                cfg.approved(maker, checker, BillingStatements.PENALTY_KEY, "{\"ratePerMonth\":0.02,\"graceDays\":5,\"revenueCode\":\"PENALTY\"}",
                        AccountingFixtures.EPOCH);
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        office = new OrgFixtures(ctx).unit(chief, "BL" + sfx, AccountingFixtures.EPOCH);
        customer = Actors.as(officer, () -> master.saveCustomer(null, new MasterService.CustomerInput("C" + sfx, "Synthetic Lessee " + sfx, "123-456-789-000",
                "12 Test Street, Mandaluyong", "lessee" + sfx + "@example.test", "0917" + sfx, "CORPORATION", true))).id();
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND u.public_id = :u""").param("c", code).param("u", office)
                .query(BigDecimal.class).single();
    }

    private String eisStatus(String docNo, String event) {
        return jdbc.sql("SELECT status FROM bill.eis_submission WHERE doc_no = :n AND event = :e").param("n", docNo).param("e", event).query(String.class).single();
    }

    @Autowired
    OnlinePayments online;
    @Autowired
    SimulatedGateway gateway;

    /** MP 14-01 to 14-04: a payment is recorded only on the gateway's own word, once, and never with card data. */
    @Test
    @org.junit.jupiter.api.Tag("MP-14-02")
    void onlinePaymentsAreRecordedOnlyWhenTheGatewayConfirmsThem() {
        var bill = finalizedBill(today, today.plusDays(30));
        var link = Actors.as(officer, () -> online.create(bill.id(), "SIMULATED"));
        assertThat(link.status()).isEqualTo("PENDING");
        assertThat(link.amount()).isEqualByComparingTo(bill.balance());
        assertThat(link.checkoutUrl()).startsWith("https://gateway.simulated.invalid/pay/");
        // a forged callback is refused; a genuine one for an unpaid link changes nothing
        assertThat(online.callback("SIMULATED", java.util.Map.of("x-simulated-signature", "forged"), "{\"reference\":\"" + link.providerRef() + "\"}")).isFalse();
        var unpaid = gateway.callback(link.providerRef());
        assertThat(online.callback("SIMULATED", unpaid.getValue(), unpaid.getKey())).isTrue();
        assertThat(Actors.as(officer, () -> online.forBill(bill.id())).get(0).status()).isEqualTo("PENDING");

        // paid: without an approved payment order the link waits for a person; with one, the payment is recorded once
        gateway.pay(link.providerRef(), link.amount());
        if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(Bill.PRIORITY_KEY, today).isEmpty()) {
            new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(ctx).approved(maker, checker, Bill.PRIORITY_KEY,
                    "[\"PENALTY\",\"INTEREST\",\"PRINCIPAL\"]", AccountingFixtures.EPOCH);
        }
        var paid = gateway.callback(link.providerRef());
        assertThat(online.callback("SIMULATED", paid.getValue(), paid.getKey())).isTrue();
        assertThat(online.callback("SIMULATED", paid.getValue(), paid.getKey())).isTrue(); // repeated
        var settled = Actors.as(officer, () -> online.forBill(bill.id())).get(0);
        assertThat(settled.status()).isEqualTo("PAID");
        assertThat(settled.paymentId()).isNotNull();
        assertThat(Actors.as(officer, () -> bills.get(bill.id())).status()).isEqualTo("PAID");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM bill.payment WHERE reference_no = :r").param("r", "SIMULATED " + link.providerRef())
                .query(Integer.class).single()).isEqualTo(1);

        // the gateway reports another amount: held for a person, nothing recorded
        var other = finalizedBill(today, today.plusDays(30));
        var link2 = Actors.as(officer, () -> online.create(other.id(), "SIMULATED"));
        gateway.pay(link2.providerRef(), new BigDecimal("1.00"));
        assertThat(online.reconcile()).isPositive();
        assertThat(Actors.as(officer, () -> online.exceptions())).anySatisfy(x -> {
            assertThat(x.id()).isEqualTo(link2.id());
            assertThat(x.status()).isEqualTo("MISMATCH");
        });
        assertThat(Actors.as(officer, () -> bills.get(other.id())).paid()).isEqualByComparingTo("0");

        // a refund goes back through the gateway and the payment goes for voiding
        var refunded = Actors.as(officer, () -> online.refund(link.id(), "Paid twice (synthetic)"));
        assertThat(refunded.status()).isEqualTo("REFUNDED");
        assertThatThrownBy(() -> Actors.as(officer, () -> online.refund(link.id(), "again"))).isInstanceOf(Errors.Conflict.class);
        // no card data is kept: the link holds only the gateway's reference
        assertThat(jdbc.sql("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'bill' AND (COLUMN_NAME LIKE '%card%' OR COLUMN_NAME LIKE '%pan%' "
                + "OR COLUMN_NAME LIKE '%cvv%')").query(Integer.class).single()).isZero();
    }

    private static BillService.LineInput line(String kind, String component, String code, String desc, String qty, String price, String discount, String tax) {
        return new BillService.LineInput(kind, component, code, desc, new BigDecimal(qty), new BigDecimal(price), discount == null ? null : new BigDecimal(discount),
                tax);
    }

    private BillService.BillView finalizedBill(LocalDate date, LocalDate due) {
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, date, due, "Office space rental " + sfx, List.of(
                line("ITEM", "PRINCIPAL", "RENT", "Rent, 1 month", "1", "10000.00", null, "VAT"),
                line("ITEM", "PENALTY", "PENALTY", "Late payment penalty", "1", "500.00", null, null),
                line("SHIPPING", "PRINCIPAL", "SHIPPING", "Delivery of keys", "1", "250.00", null, "VAT_INCL")))));
        return Actors.as(officer, () -> bills.finalizeBill(draft.id()));
    }

    private PaymentService.PaymentInput pay(List<UUID> billIds, String amount, List<String> priority) {
        return new PaymentService.PaymentInput(customer, today, "BANK_TRANSFER", "TRF-" + sfx + amount, new BigDecimal(amount), "OPERATING", office, billIds,
                priority, null);
    }

    @Test
    void billsArePaidByPriorityWithReceiptsAndVoidsKeepTheirNumbers() {
        var bill = finalizedBill(today, today.plusDays(30));
        assertThat(bill.status()).isEqualTo("FINALIZED");
        assertThat(bill.billNo()).startsWith("EB-OPERATING-");
        assertThat(bill.taxTotal()).isEqualByComparingTo("1226.79");   // 1,200 + 26.79 inside the 250
        assertThat(bill.total()).isEqualByComparingTo("11950.00");
        assertThat(gl(RECEIVABLE)).isEqualByComparingTo("11950.00");
        assertThat(gl(RENT)).isEqualByComparingTo("-10000.00");
        assertThat(gl(SHIPPING)).isEqualByComparingTo("-223.21");
        assertThat(gl(VAT)).isEqualByComparingTo("-1226.79");
        assertThat(eisStatus(bill.billNo(), "ISSUE")).isEqualTo("ACCEPTED");   // sent right after it committed
        assertThat(Actors.as(officer, () -> bills.send(bill.id(), null)).status()).isEqualTo("SENT");

        // without a priority and no approved default, the cashier must give one
        if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(Bill.PRIORITY_KEY, today).isEmpty()) { // set by the online-payment test
            assertThatThrownBy(() -> Actors.as(officer, () -> payments.record(pay(List.of(bill.id()), "1000.00", null)))).isInstanceOf(Errors.RuleViolation.class);
        }
        // 1,000: the penalty first, then the rent
        var p1 = Actors.as(officer, () -> payments.record(pay(List.of(bill.id()), "1000.00", List.of("PENALTY", "INTEREST", "PRINCIPAL"))));
        assertThat(p1.applications()).extracting(PaymentService.ApplicationView::component).containsExactly("PENALTY", "PRINCIPAL");
        assertThat(p1.documentKind()).isEqualTo("E_RECEIPT");
        assertThat(p1.documentNo()).startsWith("ER-OPERATING-");
        assertThat(Actors.as(officer, () -> bills.get(bill.id())).status()).isEqualTo("PARTIALLY_PAID");
        assertThat(gl(CASH)).isEqualByComparingTo("1000.00");
        assertThat(gl(RECEIVABLE)).isEqualByComparingTo("10950.00");
        assertThat(eisStatus(p1.documentNo(), "ISSUE")).isEqualTo("ACCEPTED");
        // a partly paid bill cannot be cancelled
        assertThatThrownBy(() -> Actors.as(officer, () -> bills.requestCancel(bill.id(), "Wrong customer"))).isInstanceOf(Errors.Conflict.class);

        // 11,000 settles the rest; 50 is kept as an advance
        var p2 = Actors.as(officer, () -> payments.record(pay(List.of(bill.id()), "11000.00", List.of("PRINCIPAL", "INTEREST", "PENALTY"))));
        assertThat(p2.unapplied()).isEqualByComparingTo("50.00");
        assertThat(Actors.as(officer, () -> bills.get(bill.id())).status()).isEqualTo("PAID");
        assertThat(gl(RECEIVABLE)).isEqualByComparingTo("0");
        assertThat(gl(ADVANCES)).isEqualByComparingTo("-50.00");
        var ledger = Actors.as(officer, () -> reports.ledger(customer));
        assertThat(ledger.balance()).isEqualByComparingTo("0");
        assertThat(ledger.advances()).isEqualByComparingTo("50.00");
        assertThat(ledger.documents()).hasSize(2);

        // voiding the second payment needs approval; the receipt keeps its number as voided
        Actors.as(officer, () -> payments.requestVoid(p2.id(), "Bank transfer bounced"));
        assertThatThrownBy(() -> wf.approve(Bill.CANCEL_WORKFLOW, "PAYMENT:" + p2.id(), officer)).isInstanceOf(RuntimeException.class);
        wf.approve(Bill.CANCEL_WORKFLOW, "PAYMENT:" + p2.id(), supervisor);
        var doc = Actors.as(officer, () -> payments.document(Actors.as(officer, () -> payments.list(customer)).stream()
                .filter(p -> p.id().equals(p2.id())).findFirst().orElseThrow().documentId()));
        assertThat(doc.status()).isEqualTo("VOIDED");
        assertThat(doc.docNo()).isEqualTo(p2.documentNo());
        assertThat(doc.voidReason()).isEqualTo("Bank transfer bounced");
        assertThat(Actors.as(officer, () -> bills.get(bill.id())).balance()).isEqualByComparingTo("10950.00");
        assertThat(gl(RECEIVABLE)).isEqualByComparingTo("10950.00");
        assertThat(gl(ADVANCES)).isEqualByComparingTo("0");
        assertThat(eisStatus(p2.documentNo(), "CANCEL")).isEqualTo("ACCEPTED");
        // the next receipt follows on: the voided number is not reused
        var p3 = Actors.as(officer, () -> payments.record(pay(List.of(bill.id()), "100.00", List.of("PENALTY", "INTEREST", "PRINCIPAL"))));
        assertThat(p3.documentNo()).isGreaterThan(p2.documentNo());

        // the cashier finds the customer by phone, and the bill by its number
        var lookup = Actors.as(officer, () -> reports.lookup("0917" + sfx));
        assertThat(lookup.customers()).extracting(MasterService.CustomerView::id).containsExactly(customer);
        assertThat(Actors.as(officer, () -> reports.lookup(bill.billNo())).bills()).hasSize(1);
    }

    private BillService.BillView rentBill(UUID who, LocalDate date, LocalDate due, String amount) {
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(who, "OPERATING", office, date, due, "Rent " + sfx,
                List.of(line("ITEM", "PRINCIPAL", "RENT", "Rent", "1", amount, null, null)))));
        return Actors.as(officer, () -> bills.finalizeBill(draft.id()));
    }

    /** TOR 16.1: a recurring schedule raises a bill each period, catching up missed ones once; a paused one raises none. */
    @Test
    @Tag("TOR-16.1")
    void recurringSchedulesRaiseTheirBillsOncePerPeriod() {
        var first = today.minusMonths(2).getYear() == today.getYear() ? today.minusMonths(2) : today.withDayOfYear(1);
        var expected = (int) java.time.temporal.ChronoUnit.MONTHS.between(first, today) + 1;
        var r = Actors.as(officer, () -> statements.createRecurring(new BillingStatements.RecurringInput(customer, "OPERATING", office, "Monthly rent " + sfx,
                "Office space, 2nd floor (synthetic)", List.of(line("ITEM", "PRINCIPAL", "RENT", "Rent, 1 month", "1", "8000.00", null, null)), "MONTHLY",
                first, null, 15, true)));
        assertThat(r.amountPerBill()).isEqualByComparingTo("8000.00");
        assertThatThrownBy(() -> Actors.as(officer, () -> statements.createRecurring(new BillingStatements.RecurringInput(customer, "OPERATING", office, "x",
                null, List.of(line("ITEM", "PRINCIPAL", "NO_SUCH", "x", "1", "1.00", null, null)), "MONTHLY", first, null, 0, false))))
                .isInstanceOf(Errors.RuleViolation.class);
        var g = Actors.as(officer, () -> statements.generateDue(today));
        assertThat(g.raised()).isEqualTo(expected);
        assertThat(g.finalized()).isEqualTo(expected);
        assertThat(g.problems()).isEmpty();
        var after = Actors.as(officer, () -> statements.recurringList()).stream().filter(x -> x.id().equals(r.id())).findFirst().orElseThrow();
        assertThat(after.billsRaised()).isEqualTo(expected);
        assertThat(after.nextBillDate()).isAfter(today);
        assertThat(Actors.as(officer, () -> statements.generateDue(today)).raised()).isZero(); // each period once
        var raised = Actors.as(officer, () -> bills.list(customer, null)).stream().filter(b -> b.particulars().startsWith("Monthly rent " + sfx)).toList();
        assertThat(raised).hasSize(expected).allSatisfy(b -> {
            assertThat(b.status()).isEqualTo("FINALIZED");
            assertThat(b.narrative()).isEqualTo("Office space, 2nd floor (synthetic)");
            assertThat(b.dueDate()).isEqualTo(b.billDate().plusDays(15));
        });
        Actors.as(officer, () -> statements.setRecurringStatus(r.id(), "PAUSED"));
        assertThat(Actors.as(officer, () -> statements.generateDue(today.plusMonths(2))).raised()).isZero();
    }

    /** TOR 16.1: penalties on late payment are computed, adjusted with a reason and billed, net of those already billed. */
    @Test
    @Tag("TOR-16.1")
    void latePaymentPenaltiesAreComputedAdjustedAndBilled() {
        var late = rentBill(customer, today.minusDays(70), today.minusDays(60), "10000.00");
        var p = Actors.as(officer, () -> statements.assessPenalties(today)).stream().filter(x -> x.billNo().equals(late.billNo())).findFirst().orElseThrow();
        assertThat(p.daysLate()).isEqualTo(60);
        assertThat(p.monthsLate()).isEqualTo(2);
        assertThat(p.computed()).isEqualByComparingTo("400.00");
        assertThatThrownBy(() -> Actors.as(officer, () -> statements.penaltyBill(late.id(), new BigDecimal("300.00"), null, null)))
                .isInstanceOf(Errors.RuleViolation.class);
        var penalty = Actors.as(officer, () -> statements.penaltyBill(late.id(), new BigDecimal("300.00"), "Partial waiver approved (synthetic)", null));
        assertThat(penalty.status()).isEqualTo("DRAFT");
        assertThat(penalty.penaltyOfBillNo()).isEqualTo(late.billNo());
        assertThat(penalty.lines()).singleElement().satisfies(l -> {
            assertThat(l.component()).isEqualTo("PENALTY");
            assertThat(l.total()).isEqualByComparingTo("300.00");
        });
        assertThat(penalty.narrative()).contains("computed 400.00").contains("Partial waiver");
        Actors.as(officer, () -> bills.finalizeBill(penalty.id()));
        var again = Actors.as(officer, () -> statements.assessPenalties(today)).stream().filter(x -> x.billNo().equals(late.billNo())).findFirst().orElseThrow();
        assertThat(again.alreadyBilled()).isEqualByComparingTo("300.00");
        assertThat(again.computed()).isEqualByComparingTo("100.00");
        // a bill not yet past its grace period is not penalized
        var fresh = rentBill(customer, today, today, "500.00");
        assertThat(Actors.as(officer, () -> statements.assessPenalties(today))).noneSatisfy(x -> assertThat(x.billNo()).isEqualTo(fresh.billNo()));
    }

    /** TOR 16.4, 16.5: a corrected bill replaces a cancelled one, keeps the narrative and shows its history. */
    @Test
    @Tag("TOR-16.4")
    void aCorrectionReplacesTheCancelledBillAndShowsItsHistory() {
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, today, today.plusDays(30), "Venue " + sfx,
                List.of(line("ITEM", "PRINCIPAL", "RENT", "Function hall", "1", "15000.00", null, null)))));
        Actors.as(officer, () -> bills.setNarrative(draft.id(), "Function hall, 8 hours, with sound system and 100 chairs (synthetic)"));
        var original = Actors.as(officer, () -> bills.finalizeBill(draft.id()));
        var correction = Actors.as(officer, () -> statements.correct(original.id(), "Wrong rate"));
        assertThat(Actors.as(officer, () -> bills.get(original.id())).status()).isEqualTo("CANCEL_PENDING");
        assertThat(correction.replacesBillNo()).isEqualTo(original.billNo());
        assertThat(correction.narrative()).startsWith("Function hall, 8 hours");
        assertThatThrownBy(() -> Actors.as(officer, () -> bills.finalizeBill(correction.id()))).isInstanceOf(Errors.Conflict.class)
                .hasMessageContaining(original.billNo());
        wf.approve(Bill.CANCEL_WORKFLOW, "BILL:" + original.id(), supervisor);
        var reissued = Actors.as(officer, () -> bills.finalizeBill(correction.id()));
        assertThat(reissued.billNo()).isNotEqualTo(original.billNo());
        assertThat(Actors.as(officer, () -> statements.history(reissued.id()))).extracting(BillingStatements.HistoryEntry::relation)
                .containsExactly("REPLACED", "THIS");
        assertThat(Actors.as(officer, () -> statements.history(original.id()))).extracting(BillingStatements.HistoryEntry::relation)
                .containsExactly("THIS", "REPLACEMENT");
        // a cancelled bill is not corrected again
        assertThatThrownBy(() -> Actors.as(officer, () -> statements.correct(original.id(), "again"))).isInstanceOf(Errors.Conflict.class);
    }

    /** TOR 16.1-16.3: internal customers, accounts grouped under a customer, and statements by customer, range, office and delinquency. */
    @Test
    @Tag("TOR-16.2")
    void statementsCoverAccountsRangesOfficesAndDelinquentCustomers() {
        var internal = Actors.as(officer, () -> statements.internalCustomer(new BillingStatements.InternalInput("I" + sfx, null, office)));
        assertThat(internal.customerType()).isEqualTo("INTERNAL");
        assertThat(internal.name()).isEqualTo("BL" + sfx + " (internal)");
        var account = Actors.as(officer, () -> master.saveCustomer(null, new MasterService.CustomerInput("CA" + sfx, "Synthetic Lessee " + sfx + " (branch)",
                null, null, null, null, "CORPORATION", true))).id();
        Actors.as(officer, () -> {
            statements.groupAccount(account, customer);
            return null;
        });
        assertThatThrownBy(() -> Actors.as(officer, () -> {
            statements.groupAccount(customer, account);
            return null;
        })).isInstanceOf(Errors.RuleViolation.class);
        rentBill(customer, today.minusDays(40), today.minusDays(35), "1000.00");
        rentBill(account, today, today.plusDays(30), "2500.00");

        var consolidated = Actors.as(officer, () -> statements.statements(new BillingStatements.StatementQuery(customer, null, null, null, false, null, today, true)));
        assertThat(consolidated).singleElement().satisfies(st -> {
            assertThat(st.accounts()).extracting(BillingStatements.AccountTotal::customerNo).containsExactly("C" + sfx, "CA" + sfx);
            assertThat(st.balance()).isEqualByComparingTo("3500.00");
            assertThat(st.overdue()).isEqualByComparingTo("1000.00");
            assertThat(st.maxDaysOverdue()).isEqualTo(35);
        });
        // delinquent accounts over 30 days, in a range of customer numbers (this test's one; others' customers share the prefix)
        var delinquent = Actors.as(officer, () -> statements.statements(new BillingStatements.StatementQuery(null, "C" + sfx, "C" + sfx, null, true, 30, today,
                false)));
        assertThat(delinquent).extracting(BillingStatements.Statement::customerNo).containsExactly("C" + sfx);
        var byOffice = Actors.as(officer, () -> statements.statements(new BillingStatements.StatementQuery(null, null, null, office, false, null, today, false)));
        assertThat(byOffice).extracting(BillingStatements.Statement::customerNo).containsExactlyInAnyOrder("C" + sfx, "CA" + sfx);
    }

    @Test
    void anUnpaidBillIsCancelledWithApprovalAndReported() {
        var bill = finalizedBill(today, today);
        Actors.as(officer, () -> bills.requestCancel(bill.id(), "Billed to the wrong lessee"));
        wf.approve(Bill.CANCEL_WORKFLOW, "BILL:" + bill.id(), supervisor);
        var after = Actors.as(officer, () -> bills.get(bill.id()));
        assertThat(after.status()).isEqualTo("CANCELLED");
        assertThat(after.billNo()).isEqualTo(bill.billNo());
        assertThat(gl(RECEIVABLE)).isEqualByComparingTo("0");
        assertThat(gl(RENT)).isEqualByComparingTo("0");
        assertThat(eisStatus(bill.billNo(), "CANCEL")).isEqualTo("ACCEPTED");
    }

    @Test
    void aCashSaleIssuesAnEInvoiceAndItsVoidUndoesTheSale() {
        var sale = Actors.as(officer, () -> payments.cashSale(new PaymentService.CashSaleInput(customer, today, "CASH", null, "OPERATING", office,
                "Sale of bid documents " + sfx, List.of(line("ITEM", "PRINCIPAL", "RENT", "Bid documents", "2", "500.00", null, "VAT")))));
        assertThat(sale.documentKind()).isEqualTo("E_INVOICE");
        assertThat(sale.documentNo()).startsWith("EI-OPERATING-");
        assertThat(sale.amount()).isEqualByComparingTo("1120.00");
        assertThat(gl(CASH)).isEqualByComparingTo("1120.00");
        assertThat(gl(RECEIVABLE)).isEqualByComparingTo("0");
        assertThat(gl(VAT)).isEqualByComparingTo("-120.00");
        var billNo = sale.applications().get(0).billNo();
        // the sale's bill is not reported separately: the e-invoice is
        assertThat(jdbc.sql("SELECT COUNT(*) FROM bill.eis_submission WHERE doc_no = :n").param("n", billNo).query(Long.class).single()).isZero();
        assertThat(eisStatus(sale.documentNo(), "ISSUE")).isEqualTo("ACCEPTED");
        Actors.as(officer, () -> payments.requestVoid(sale.id(), "Customer returned the documents"));
        wf.approve(Bill.CANCEL_WORKFLOW, "PAYMENT:" + sale.id(), supervisor);
        assertThat(gl(CASH)).isEqualByComparingTo("0");
        assertThat(gl(RENT)).isEqualByComparingTo("0");
        assertThat(gl(VAT)).isEqualByComparingTo("0");
        assertThat(Actors.as(officer, () -> bills.list(customer, null)).get(0).status()).isEqualTo("CANCELLED");
    }

    @Test
    void otherModulesBillOnceAndTheEisQueueRetriesAndAlerts() {
        var request = new BillingApi.BillRequest("test-module", "LEASE-" + sfx, "C" + sfx, "OPERATING", office, today, today.plusDays(15),
                "Lease from another module", List.of(new BillingApi.Line("Lease", "RENT", "PRINCIPAL", BigDecimal.ONE, new BigDecimal("3000.00"), null, null, false)));
        // the transport fails once: the submission waits to be retried
        simulator.next(EisTransport.Outcome.RETRY, "Connection timed out (simulated)");
        var id = Actors.as(officer, () -> tx.execute(s -> api.issue(request)));
        var again = Actors.as(officer, () -> tx.execute(s -> api.issue(request)));
        assertThat(again).isEqualTo(id);
        var bill = Actors.as(officer, () -> bills.get(id));
        assertThat(bill.sourceModule()).isEqualTo("test-module");
        assertThat(eisStatus(bill.billNo(), "ISSUE")).isEqualTo("QUEUED");
        jdbc.sql("UPDATE bill.eis_submission SET next_attempt_at = DATEADD(MINUTE, -1, SYSUTCDATETIME()) WHERE doc_no = :n").param("n", bill.billNo()).update();
        eis.processDue();
        assertThat(eisStatus(bill.billNo(), "ISSUE")).isEqualTo("ACCEPTED");
        assertThat(jdbc.sql("SELECT attempts FROM bill.eis_submission WHERE doc_no = :n").param("n", bill.billNo()).query(Integer.class).single()).isEqualTo(2);

        // a rejection stops the retries and alerts the EIS administrators
        simulator.next(EisTransport.Outcome.REJECTED, "Invalid buyer TIN (simulated)");
        var rejected = finalizedBill(today, today);
        assertThat(eisStatus(rejected.billNo(), "ISSUE")).isEqualTo("REJECTED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND subject LIKE :s").param("u", supervisor)
                .param("s", "%" + rejected.billNo() + "%").query(Long.class).single()).isPositive();
        assertThat(Actors.as(supervisor, () -> eis.list("REJECTED"))).extracting(EisService.SubmissionView::docNo).contains(rejected.billNo());

        // real-time reporting cannot be switched off once it is marked mandatory
        var cfg = new ConfigTestSupport(ctx);
        cfg.approved(maker, checker, Bill.MANDATORY_KEY, "true", today);
        assertThatThrownBy(() -> cfg.approved(maker, checker, Bill.REALTIME_KEY, "false", today.plusDays(1))).isInstanceOf(Errors.RuleViolation.class);
    }

    @Test
    void overdueBillsAreAgedAndNotified() {
        var start = today.minusDays(45).getYear() == today.getYear() ? today.minusDays(45) : LocalDate.of(today.getYear(), 1, 1);
        var bill = finalizedBill(start, start.plusDays(5));
        var aging = Actors.as(officer, () -> reports.aging(today, null));
        var row = aging.rows().stream().filter(r -> r.billNo().equals(bill.billNo())).findFirst().orElseThrow();
        assertThat(row.daysPastDue()).isPositive();
        assertThat(row.balance()).isEqualByComparingTo("11950.00");
        assertThat(reports.remindOverdue()).isPositive();
        assertThat(reports.remindOverdue()).isZero(); // once a day
        assertThat(jdbc.sql("SELECT COUNT(*) FROM ntf.notification WHERE recipient_user_id = :u AND category = 'BILLING'").param("u", officer)
                .query(Long.class).single()).isPositive();
    }
}
