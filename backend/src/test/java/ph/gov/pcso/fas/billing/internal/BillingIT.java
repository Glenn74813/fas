package ph.gov.pcso.fas.billing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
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
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.billing.BillingApi;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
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
            if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(BillingStatements.PENALTY_KEY, today).filter(v -> v.versionId() != null).isEmpty()) {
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
        assertThat(online.callback("SIMULATED", java.util.Map.of("x-simulated-signature", "forged"), "{\"reference\":\"" + link.providerRef() + "\"}", "127.0.0.1")).isFalse();
        var unpaid = gateway.callback(link.providerRef());
        assertThat(online.callback("SIMULATED", unpaid.getValue(), unpaid.getKey(), "127.0.0.1")).isTrue();
        assertThat(Actors.as(officer, () -> online.forBill(bill.id())).get(0).status()).isEqualTo("PENDING");

        // paid: without an approved payment order the link waits for a person; with one, the payment is recorded once
        gateway.pay(link.providerRef(), link.amount());
        if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(Bill.PRIORITY_KEY, today).filter(v -> v.versionId() != null).isEmpty()) {
            new ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport(ctx).approved(maker, checker, Bill.PRIORITY_KEY,
                    "[\"PENALTY\",\"INTEREST\",\"PRINCIPAL\"]", AccountingFixtures.EPOCH);
        }
        var paid = gateway.callback(link.providerRef());
        assertThat(online.callback("SIMULATED", paid.getValue(), paid.getKey(), "127.0.0.1")).isTrue();
        assertThat(online.callback("SIMULATED", paid.getValue(), paid.getKey(), "127.0.0.1")).isFalse(); // replayed: refused (TOR 1.21)
        var again = gateway.callback(link.providerRef());
        assertThat(online.callback("SIMULATED", again.getValue(), again.getKey(), "127.0.0.1")).isTrue(); // a fresh one changes nothing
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

        // a refund is requested, goes to the gateway only when another person approves it (BILL_REFUND), and voids the payment
        var requested = Actors.as(officer, () -> online.refund(link.id(), "Paid twice (synthetic)"));
        assertThat(requested.status()).isEqualTo("PAID");
        assertThat(requested.pendingAction()).isEqualTo("REFUND");
        assertThat(gateway.status(link.providerRef()).state()).isEqualTo(ph.gov.pcso.fas.billing.PaymentGateway.State.PAID);
        assertThatThrownBy(() -> Actors.as(officer, () -> online.refund(link.id(), "again"))).isInstanceOf(Errors.Conflict.class);
        var action = jdbc.sql("SELECT a.public_id FROM bill.gateway_action a JOIN bill.payment_intent i ON i.id = a.intent_id WHERE i.public_id = :id")
                .param("id", link.id()).query(java.util.UUID.class).single();
        wf.approve(OnlinePayments.REFUND_WORKFLOW, action, supervisor);
        var refunded = Actors.as(officer, () -> online.forBill(bill.id())).get(0);
        assertThat(refunded.status()).isEqualTo("REFUNDED");
        assertThat(jdbc.sql("SELECT status FROM bill.payment WHERE reference_no = :r").param("r", "SIMULATED " + link.providerRef()).query(String.class)
                .single()).isEqualTo("VOIDED");
        assertThatThrownBy(() -> Actors.as(officer, () -> online.refund(link.id(), "again"))).isInstanceOf(Errors.Conflict.class);
        // no card data is kept: the link holds only the gateway's reference
        assertThat(jdbc.sql("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'bill' AND (COLUMN_NAME LIKE '%card%' OR COLUMN_NAME LIKE '%pan%' "
                + "OR COLUMN_NAME LIKE '%cvv%')").query(Integer.class).single()).isZero();
    }

    /**
     * TOR 1.22, CL-102c: billing templates are numbered versions with effective dates, approved by another person; a bill
     * is issued with the version in force on its date; a scheduled version is compared, restored through approval and
     * retired before it takes effect, every step audited.
     */
    @Test
    @Tag("TOR-1.22")
    @Tag("MP-13.1-03")
    void billingTemplatesAreVersionedWithEffectiveDatesRestoreAndComparison() {
        var current = master.inUse(Template.Kind.BILL);
        var currentView = Actors.as(officer, () -> master.template(current.getPublicId())).orElseThrow();
        assertThat(currentView.status()).isEqualTo("APPROVED");
        var later = today.plusDays(30);
        var proposed = Actors.as(officer, () -> master.requestTemplate("BILL", "Test BILL scheduled " + sfx, new MasterService.Layout("Synthetic BILL",
                List.of("Test header", "Scheduled header " + sfx), List.of("Test footer"), List.of("TIN", "BARCODE")), later, "Header per synthetic memo " + sfx));
        assertThat(proposed.status()).isEqualTo("PENDING");
        assertThat(proposed.versionNo()).isGreaterThan(current.getVersionNo());
        assertThat(proposed.effectiveFrom()).isEqualTo(later);
        // maker and checker differ
        assertThatThrownBy(() -> wf.approve(Bill.TEMPLATE_WORKFLOW, proposed.id(), officer)).isInstanceOf(DomainException.class);
        wf.approve(Bill.TEMPLATE_WORKFLOW, proposed.id(), supervisor);
        var scheduled = Actors.as(officer, () -> master.template(proposed.id())).orElseThrow();
        assertThat(scheduled.status()).isEqualTo("SCHEDULED");
        assertThat(scheduled.decidedBy()).isEqualTo("Billing Supervisor");

        // a bill dated today is issued with the version in force today; documents dated from the effective date get the new one
        var bill = finalizedBill(today, today.plusDays(30));
        assertThat(bill.templateId()).isEqualTo(current.getPublicId());
        assertThat(master.inUse(Template.Kind.BILL, later.plusDays(1)).getPublicId()).isEqualTo(proposed.id());
        assertThat(master.inUse(Template.Kind.BILL, today).getPublicId()).isEqualTo(current.getPublicId());

        // the two versions compared
        var diff = Actors.as(officer, () -> master.compareTemplates(current.getPublicId(), proposed.id()));
        assertThat(diff.left()).isEqualTo("Version " + current.getVersionNo());
        assertThat(diff.fields()).filteredOn(f -> f.field().equals("Effective from")).singleElement().satisfies(f -> assertThat(f.changed()).isTrue());
        assertThat(diff.lines()).anySatisfy(l -> {
            assertThat(l.change()).isEqualTo("ADDED");
            assertThat(l.text()).isEqualTo("Header: Scheduled header " + sfx);
        });

        // restoring the version in force today: a new proposal copying it, approved like any other
        var restored = Actors.as(officer, () -> master.restoreTemplate(current.getPublicId(), later.plusDays(15), "Back to the earlier header (synthetic)"));
        assertThat(restored.status()).isEqualTo("PENDING");
        assertThat(restored.restoredFromVersion()).isEqualTo(current.getVersionNo());
        assertThat(restored.layout()).isEqualTo(currentView.layout());
        assertThat(restored.changeNote()).startsWith("Restores version " + current.getVersionNo());
        assertThatThrownBy(() -> wf.approve(Bill.TEMPLATE_WORKFLOW, restored.id(), officer)).isInstanceOf(DomainException.class);
        wf.approve(Bill.TEMPLATE_WORKFLOW, restored.id(), supervisor);
        assertThat(master.inUse(Template.Kind.BILL, later.plusDays(20)).getPublicId()).isEqualTo(restored.id());
        assertThat(Actors.as(officer, () -> master.compareTemplates(current.getPublicId(), restored.id())).added()).isZero();

        // scheduled versions are retired before they take effect, by an approver, with a reason; the version in force cannot be
        assertThatThrownBy(() -> Actors.as(officer, () -> master.retireTemplate(proposed.id(), "x"))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(supervisor, () -> master.retireTemplate(current.getPublicId(), "x"))).isInstanceOf(Errors.RuleViolation.class);
        for (var id : List.of(proposed.id(), restored.id())) {
            var retired = Actors.as(supervisor, () -> master.retireTemplate(id, "Superseded by a later memo (synthetic)"));
            assertThat(retired.status()).isEqualTo("RETIRED");
            assertThat(retired.retiredBy()).isEqualTo("Billing Supervisor");
        }
        assertThat(master.inUse(Template.Kind.BILL, later.plusDays(20)).getPublicId()).isEqualTo(current.getPublicId());
        // history is kept: every version listed with its number; deleting a version is refused by the database
        assertThat(Actors.as(officer, () -> master.templates())).extracting(MasterService.TemplateView::id).contains(proposed.id(), restored.id(), current.getPublicId());
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM bill.template WHERE public_id = :id").param("id", proposed.id()).update()).hasMessageContaining("kept on record");
        for (var action : List.of("TEMPLATE_PROPOSED", "TEMPLATE_RESTORE_PROPOSED", "TEMPLATE_APPROVED", "TEMPLATE_RETIRED")) {
            assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = :a AND module = 'billing'").param("a", action).query(Long.class).single())
                    .as(action).isPositive();
        }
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
        if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(Bill.PRIORITY_KEY, today).filter(v -> v.versionId() != null).isEmpty()) { // set by the online-payment test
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
        // an e-receipt is a supplementary document (RR 7-2024): its print says it is not valid for claim of input tax
        assertThat(Actors.as(officer, () -> ctx.getBean(BillingDocuments.class).data("BIR_INVOICE", p1.documentId().toString(), Map.of())))
                .containsEntry("isSupplementary", true).containsEntry("title", "ACKNOWLEDGMENT RECEIPT");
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
        // an amount other than the computed is approved by another person first (TOR 16.1, increment 94)
        assertThat(penalty.chargeAdjustmentStatus()).isEqualTo("PENDING");
        wf.approve(BillingChargeAdjustments.WORKFLOW, Actors.as(officer, () -> ctx.getBean(BillingChargeAdjustments.class).forBill(penalty.id())).id(),
                supervisor);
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
            assertThat(st.accounts()).extracting(AccountStatements.AccountTotal::customerNo).containsExactly("C" + sfx, "CA" + sfx);
            assertThat(st.balance()).isEqualByComparingTo("3500.00");
            assertThat(st.overdue()).isEqualByComparingTo("1000.00");
            assertThat(st.maxDaysOverdue()).isEqualTo(35);
        });
        // delinquent accounts over 30 days, in a range of customer numbers (this test's one; others' customers share the prefix)
        var delinquent = Actors.as(officer, () -> statements.statements(new BillingStatements.StatementQuery(null, "C" + sfx, "C" + sfx, null, true, 30, today,
                false)));
        assertThat(delinquent).extracting(AccountStatements.Statement::customerNo).containsExactly("C" + sfx);
        var byOffice = Actors.as(officer, () -> statements.statements(new BillingStatements.StatementQuery(null, null, null, office, false, null, today, false)));
        assertThat(byOffice).extracting(AccountStatements.Statement::customerNo).containsExactlyInAnyOrder("C" + sfx, "CA" + sfx);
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

    /** RMC 98-2026: an e-invoice is in the BIR's structured format, reaches its buyer electronically, and its data can be extracted. */
    @Test
    void anEInvoiceIsInTheBirFormatAndReachesItsBuyerByEMailLinkAndQrCode() throws Exception {
        var sale = Actors.as(officer, () -> payments.cashSale(new PaymentService.CashSaleInput(customer, today, "CASH", null, "OPERATING", office,
                "Sale of bid documents " + sfx, List.of(line("ITEM", "PRINCIPAL", "RENT", "Bid documents", "2", "500.00", null, "VAT"),
                        line("ITEM", "PRINCIPAL", "RENT", "Exempt form", "1", "80.00", null, null)))));
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        // the BIR's format: one JSON per transaction classification, each with its own EIS unique ID
        var row = jdbc.sql("SELECT bir_json, eis_unique_ids FROM bill.eis_submission WHERE doc_no = :n AND event = 'ISSUE'").param("n", sale.documentNo())
                .query().singleRow();
        var docs = json.readTree((String) row.get("bir_json"));
        assertThat(docs).hasSize(2);
        assertThat(docs.get(0).path("CompInvoiceId").asText()).isEqualTo(sale.documentNo());
        assertThat(docs.get(0).path("DocType").asText()).isEqualTo("01");
        assertThat(docs.get(0).path("TransClass").asText()).isEqualTo("01");
        assertThat(docs.get(0).path("SellerInfo").path("Tin").asText()).isEqualTo("000111222");
        assertThat(docs.get(0).path("BuyerInfo").path("Tin").asText()).isEqualTo("123456789");
        assertThat(docs.get(0).path("ItemList").get(0).path("NetSales").decimalValue()).isEqualByComparingTo("1000");
        assertThat(docs.get(0).path("VATAmt").decimalValue()).isEqualByComparingTo("120");
        assertThat(docs.get(0).path("NetAmtPay").decimalValue()).isEqualByComparingTo("1120");
        assertThat(docs.get(1).path("TransClass").asText()).isEqualTo("03");
        assertThat(docs.get(1).path("NetAmtPay").decimalValue()).isEqualByComparingTo("80");
        var ids = ((String) row.get("eis_unique_ids")).split(",");
        assertThat(ids).hasSize(2).allMatch(id -> id.length() == 24);
        assertThat(docs.get(0).path("EisUniqueId").asText()).isEqualTo(ids[0]);

        // the buyer: e-mailed a private link as soon as the invoice committed
        var delivery = ctx.getBean(EDeliveryService.class);
        var d = Actors.as(officer, () -> delivery.find("E_INVOICE", sale.documentId())).orElseThrow();
        assertThat(d.status()).isEqualTo("SENT");
        assertThat(d.simulated()).isTrue();
        assertThat(d.email()).isEqualTo("lessee" + sfx + "@example.test");
        assertThat(d.url()).matches("http://localhost:8181/e-invoice/[A-Za-z0-9_-]{43}");
        // the link opens the invoice without an account, and gives its data in the BIR's format
        var view = ctx.getBean(EInvoiceViewController.class);
        var token = d.url().substring(d.url().lastIndexOf('/') + 1);
        var page = view.page(token);
        assertThat(page.getStatusCode().value()).isEqualTo(200);
        assertThat(page.getBody()).contains("INVOICE").contains(sale.documentNo()).contains("Synthetic Seller (test)").contains("Synthetic Lessee " + sfx)
                .contains("Bid documents").contains("1,000.00").contains("120.00").contains("1,200.00").contains("data:image/png;base64,").contains(ids[0])
                .doesNotContain("<script").doesNotContain("CANCELLED");
        assertThat(json.readTree(view.data(token).getBody()).get(0).path("EisUniqueId").asText()).isEqualTo(ids[0]);
        assertThat(view.page("x".repeat(43)).getStatusCode().value()).isEqualTo(404);
        assertThat(Actors.as(officer, () -> delivery.find("E_INVOICE", sale.documentId())).orElseThrow().viewCount()).isEqualTo(1);
        // the printed invoice carries the same link as a QR code
        assertThat(Actors.as(officer, () -> ctx.getBean(BillingDocuments.class).data("BIR_INVOICE", sale.documentId().toString(), Map.of())))
                .containsEntry("viewUrl", d.url()).containsEntry("isSupplementary", false).extractingByKey("qrImage").asString().startsWith("data:image/png;base64,");
        // it can be sent again, to another address; a wrong address is refused
        assertThat(Actors.as(officer, () -> delivery.sendAgain("E_INVOICE", sale.documentId(), "accounts" + sfx + "@example.test")).email())
                .isEqualTo("accounts" + sfx + "@example.test");
        assertThat(Actors.as(officer, () -> delivery.find("E_INVOICE", sale.documentId())).orElseThrow().status()).isEqualTo("SENT");
        assertThatThrownBy(() -> Actors.as(officer, () -> delivery.sendAgain("E_INVOICE", sale.documentId(), "not an address"))).isInstanceOf(Errors.RuleViolation.class);

        // voided: the BIR gets a credit memo naming the invoice, and the buyer's copy says it was cancelled
        Actors.as(officer, () -> payments.requestVoid(sale.id(), "Customer returned the documents"));
        wf.approve(Bill.CANCEL_WORKFLOW, "PAYMENT:" + sale.id(), supervisor);
        var cancel = json.readTree(jdbc.sql("SELECT bir_json FROM bill.eis_submission WHERE doc_no = :n AND event = 'CANCEL'").param("n", sale.documentNo())
                .query(String.class).single());
        assertThat(cancel.get(0).path("DocType").asText()).isEqualTo("03");
        assertThat(cancel.get(0).path("CorrYN").asText()).isEqualTo("Y");
        assertThat(cancel.get(0).path("PrevUniqueId").asText()).isEqualTo(ids[0]);
        assertThat(cancel.get(1).path("PrevUniqueId").asText()).isEqualTo(ids[1]);
        assertThat(view.page(token).getBody()).contains("THIS DOCUMENT WAS CANCELLED").contains("Customer returned the documents");

        // a bill gets its link when finalized; "Send" e-mails it
        var bill = finalizedBill(today, today.plusDays(30));
        assertThat(Actors.as(officer, () -> delivery.find("BILL", bill.id())).orElseThrow().status()).isEqualTo("NOT_SENT");
        Actors.as(officer, () -> bills.send(bill.id(), null));
        var sent = Actors.as(officer, () -> delivery.find("BILL", bill.id())).orElseThrow();
        assertThat(sent.status()).isEqualTo("SENT");
        assertThat(view.page(sent.url().substring(sent.url().lastIndexOf('/') + 1)).getBody()).contains("BILLING INVOICE").contains(bill.billNo());
    }

    /** TOR 1.14: a bill in a foreign currency, booked at the approved rate and collected in that currency at another rate. */
    @Test
    void aForeignCurrencyBillIsBookedAtTheApprovedRateAndItsPaymentPostsTheRealizedDifference() {
        var ids = new IdentityFixtures(ctx);
        var accountant = user(ids, "Accountant", "ACCOUNTANT");
        var chief = user(ids, "Chief Accountant", "CHIEF_ACCOUNTANT");
        var controller = user(ids, "Controller", "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        var n = System.nanoTime();
        var code = "B" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        while (jdbc.sql("SELECT COUNT(*) FROM acct.currency WHERE code = :c").param("c", code).query(Long.class).single() > 0) {
            n++;
            code = "B" + (char) ('A' + n % 26) + (char) ('A' + (n / 26) % 26);
        }
        var cur = code;
        acct.currency(accountant, cur, "Test dollar", 2);
        acct.rate(accountant, chief, cur, today, "50.00", "Reference rate (test)");
        var cash = acct.account(controller, "1BF" + sfx, "ASSET", null, true, false, null);
        var gain = acct.account(controller, "4BG" + sfx, "INCOME", null, true, false, null);
        var loss = acct.account(controller, "5BL" + sfx, "EXPENSE", null, true, false, null);
        acct.rule(chief, controller, "BILLING", "CASH_FOREIGN", "OPERATING", cur, cash);
        acct.rule(chief, controller, "FX_REALIZED", "GAIN", "OPERATING", cur, gain);
        acct.rule(chief, controller, "FX_REALIZED", "LOSS", "OPERATING", cur, loss);
        // revaluation rules too, so a later fund-wide revaluation by another test can revalue this currency
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_GAIN", "OPERATING", cur, gain);
        acct.rule(chief, controller, "FX_REVALUATION", "UNREALIZED_LOSS", "OPERATING", cur, loss);
        var billing = new ForeignBillingSupport(ctx);
        var receivableBefore = gl(RECEIVABLE);

        // 100.00 plus 12% VAT = 112.00 at 50.00: 5,600.00 receivable, 5,000.00 revenue and 600.00 output tax
        var bill = billing.finalizedBill(officer, customer, "OPERATING", office, today, 30, "Studio rental " + sfx, "RENT", "VAT", cur, "100.00", null, null);
        assertThat(bill.currency()).isEqualTo(cur);
        assertThat(bill.fcTotal()).isEqualByComparingTo("112.00");
        assertThat(bill.total()).isEqualByComparingTo("5600.00");
        assertThat(gl(RECEIVABLE).subtract(receivableBefore)).isEqualByComparingTo("5600.00");
        assertThat(gl(RENT)).isEqualByComparingTo("-5000.00");

        // a payment in another currency, or in cash at the counter, is refused
        assertThatThrownBy(() -> billing.pay(officer, customer, today, "OPERATING", office, List.of(bill.id()), "PHP", "1000.00", "TT-" + sfx, null, null))
                .isInstanceOf(Errors.RuleViolation.class);
        // half received at the bank's rate of 52.00 (with its reason): 2,912.00 for 2,800.00 carried, a gain of 112.00
        var first = billing.pay(officer, customer, today, "OPERATING", office, List.of(bill.id()), cur, "56.00", "TT-" + sfx, "52.00",
                "Bank's buying rate on the day received (test)");
        assertThat(first.amount()).isEqualByComparingTo("2912.00");
        assertThat(first.foreignAmount()).isEqualByComparingTo("56.00");
        assertThat(first.realizedFx()).isEqualByComparingTo("112.00");
        assertThat(gl(cash)).isEqualByComparingTo("2912.00");
        assertThat(gl(gain)).isEqualByComparingTo("-112.00");
        assertThat(gl(RECEIVABLE).subtract(receivableBefore)).isEqualByComparingTo("2800.00");
        var half = billing.get(officer, bill.id());
        assertThat(half.fcPaid()).isEqualByComparingTo("56.00");
        assertThat(half.paid()).isEqualByComparingTo("2800.00");
        var receipt = Actors.as(officer, () -> payments.documents(customer)).stream().filter(x -> x.docNo().equals(first.documentNo())).findFirst().orElseThrow();
        assertThat(receipt.foreignNote()).contains(cur).contains("56.00").contains("52");

        // the rest at the approved rate: no difference, the bill is paid in both currencies
        var rest = billing.pay(officer, customer, today, "OPERATING", office, List.of(bill.id()), cur, "56.00", "TT2-" + sfx, null, null);
        assertThat(rest.realizedFx()).isEqualByComparingTo("0");
        assertThat(rest.amount()).isEqualByComparingTo("2800.00");
        var paid = billing.get(officer, bill.id());
        assertThat(paid.status()).isEqualTo("PAID");
        assertThat(paid.fcPaid()).isEqualByComparingTo("112.00");
        assertThat(gl(RECEIVABLE).subtract(receivableBefore)).isEqualByComparingTo("0");
        assertThat(jdbc.sql("""
                SELECT COALESCE(SUM(l.fc_debit - l.fc_credit), 0) FROM acct.journal_line l JOIN acct.account a ON a.id = l.account_id
                WHERE a.code = :a AND l.fc_currency = :c""").param("a", cash).param("c", cur).query(BigDecimal.class).single()).isEqualByComparingTo("112.00");
    }

    /**
     * TOR 1.21: gateway callbacks only from allowed addresses and within the replay window; the settlement report
     * matched to the payments and the bank credit with the fees posted; mismatched and reversed payments resolved, and
     * refunds made, only with another person's approval.
     */
    @Test
    @Tag("TOR-1.21")
    void gatewayCallbacksSettlementsAndResolutionsAreControlled() throws Exception {
        var fx = new IdentityFixtures(ctx);
        var reconciler = user(fx, "Bank Reconciler", "BANK_RECONCILER");
        var treasurer = user(fx, "Treasurer", "TREASURER");
        var treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        var chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        var controller = user(fx, "Controller", "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        synchronized (BillingIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = '5G-FEEIT'").query(Long.class).single() == 0) {
                acct.rule(chief, controller, "GATEWAY_SETTLEMENT", "FEE", null, null, acct.account(controller, "5G-FEEIT", "EXPENSE", null, true, false, null));
                acct.rule(chief, controller, "GATEWAY_SETTLEMENT", "SUSPENSE", null, null,
                        acct.account(controller, "2G-SUSIT", "LIABILITY", null, true, false, null));
            }
            if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(Bill.PRIORITY_KEY, today).filter(v -> v.versionId() != null).isEmpty()) {
                new ConfigTestSupport(ctx).approved(maker, checker, Bill.PRIORITY_KEY, "[\"PENALTY\",\"INTEREST\",\"PRINCIPAL\"]", AccountingFixtures.EPOCH);
            }
        }
        var bankGl = acct.account(controller, "1G" + sfx, "ASSET", null, true, false, null);
        var bankCode = "GW" + sfx;
        new ph.gov.pcso.fas.cashmanagement.internal.CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, bankCode, "Synthetic Bank", "73" + sfx,
                "OPERATING", office, bankGl);

        // callbacks: refused from an address not on the allow-list, or sent outside the replay window; each refusal kept
        var bill = finalizedBill(today, today.plusDays(30));
        var link = Actors.as(officer, () -> online.create(bill.id(), "SIMULATED"));
        gateway.pay(link.providerRef(), link.amount());
        var fromElsewhere = gateway.callback(link.providerRef());
        assertThat(online.callback("SIMULATED", fromElsewhere.getValue(), fromElsewhere.getKey(), "198.51.100.7")).isFalse();
        var stale = gateway.callback(link.providerRef(), java.time.Instant.now().minusSeconds(900), "evt-stale-" + sfx);
        assertThat(online.callback("SIMULATED", stale.getValue(), stale.getKey(), "127.0.0.1")).isFalse();
        assertThat(online.callback("SIMULATED", fromElsewhere.getValue(), fromElsewhere.getKey(), "::ffff:127.0.0.1")).isTrue();
        assertThat(Actors.as(officer, () -> online.rejections())).extracting(OnlinePayments.RejectionView::reasonCode)
                .contains("ADDRESS_NOT_ALLOWED", "OUTSIDE_WINDOW");
        assertThat(Actors.as(officer, () -> online.forBill(bill.id())).get(0).status()).isEqualTo("PAID");
        var cashBefore = gl(CASH);

        // the settlement report: card numbers are refused; the payment is matched, the unknown one listed, the fee posted
        var header = "gateway,gateway_ref,settlement_date,gross_amount,fee_amount,net_amount,payout_ref,bank_account_code\n";
        var withCard = header + "SIMULATED,4111 1111 1111 1111," + today + ",100.00,0.00,100.00,PC-" + sfx + "," + bankCode + "\n";
        var refused = Actors.as(reconciler, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "GATEWAY_SETTLEMENT", "card-" + sfx + ".csv",
                new java.io.ByteArrayInputStream(withCard.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        assertThat(refused.status()).isEqualTo("HAS_ERRORS");
        var gross = link.amount();
        var net = gross.subtract(new BigDecimal("25.00"));
        var report = header + "SIMULATED," + link.providerRef() + "," + today + "," + gross + ",25.00," + net + ",PO-" + sfx + "," + bankCode + "\n"
                + "SIMULATED,UNKNOWN-" + sfx + "," + today + ",500.00,0.00,500.00,PO-" + sfx + "," + bankCode + "\n";
        var job = Actors.as(reconciler, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "GATEWAY_SETTLEMENT", "settle-" + sfx + ".csv",
                new java.io.ByteArrayInputStream(report.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        assertThat(job.status()).as(() -> Actors.as(reconciler, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.errors(ctx, job.id())))
                .isEqualTo("VALIDATED");
        Actors.as(reconciler, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, job.id()));
        assertThatThrownBy(() -> wf.approve("IMPORT_GATEWAY_SETTLEMENT", job.id(), reconciler)).isInstanceOf(DomainException.class);
        wf.approve("IMPORT_GATEWAY_SETTLEMENT", job.id(), treasurer);
        assertThat(Actors.as(reconciler, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.controls(ctx, job.id())).reconciliation())
                .isEqualTo("MATCHED");
        var gs = new ph.gov.pcso.fas.bankreconciliation.internal.GatewaySettlementTestSupport(ctx);
        var settled = gs.settlements(reconciler, null).stream().filter(x -> x.providerRef().equals(link.providerRef())).findFirst().orElseThrow();
        assertThat(settled.matchStatus()).isEqualTo("MATCHED");
        assertThat(settled.fee()).isEqualByComparingTo("25");
        var unknown = gs.settlements(reconciler, "OPEN").stream().filter(x -> x.providerRef().equals("UNKNOWN-" + sfx)).findFirst().orElseThrow();
        assertThat(unknown.matchStatus()).isEqualTo("UNMATCHED");
        var payout = gs.payouts(reconciler).stream().filter(p -> p.payoutRef().equals("PO-" + sfx)).findFirst().orElseThrow();
        assertThat(payout.net()).isEqualByComparingTo(net.add(new BigDecimal("500")));
        assertThat(payout.journalId()).isNotNull();
        assertThat(payout.bankRef()).isNull(); // not on a bank statement yet
        assertThat(gl(CASH).subtract(cashBefore)).isEqualByComparingTo(gross.negate());
        assertThat(gl("5G-FEEIT")).isEqualByComparingTo("25");
        assertThat(gl("2G-SUSIT")).isEqualByComparingTo("-500");
        assertThat(gl(bankGl)).isEqualByComparingTo(net.add(new BigDecimal("500")));
        assertThat(jdbc.sql("SELECT settled_fee FROM bill.payment_intent WHERE public_id = :id").param("id", link.id()).query(BigDecimal.class).single())
                .isEqualByComparingTo("25");
        // the bank statement with the payout's credit: matched to the payout and booked
        var statement = "bank_account_code,txn_date,bank_ref,description,reference,debit,credit,balance,opening_balance,closing_balance\n" + bankCode + ","
                + today + ",BK-" + sfx + ",Gateway payout PO-" + sfx + ",,," + payout.net() + "," + payout.net() + ",0.00," + payout.net() + "\n";
        var st = Actors.as(reconciler, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.upload(ctx, "BANK_STATEMENT", "gw-st-" + sfx + ".csv",
                new java.io.ByteArrayInputStream(statement.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        Actors.as(reconciler, () -> ph.gov.pcso.fas.imports.internal.ImportTestSupport.submit(ctx, st.id()));
        wf.approve("IMPORT_BANK_STATEMENT", st.id(), treasurer);
        assertThat(gs.payouts(reconciler).stream().filter(p -> p.payoutRef().equals("PO-" + sfx)).findFirst().orElseThrow().bankRef())
                .isEqualTo("BK-" + sfx);
        assertThat(jdbc.sql("SELECT status + '/' + match_kind FROM brec.statement_line WHERE bank_ref = :r").param("r", "BK-" + sfx).query(String.class)
                .single()).isEqualTo("MATCHED/BOOKED");
        // the payment not matched is cleared with a note
        assertThatThrownBy(() -> gs.resolve(reconciler, unknown.id(), " ")).isInstanceOf(Errors.RuleViolation.class);
        var cleared = gs.resolve(reconciler, unknown.id(), "Belongs to another merchant; refunded by the gateway, journal out of suspense (synthetic)");
        assertThat(cleared.resolved()).isTrue();
        assertThat(cleared.resolvedBy()).isEqualTo("Bank Reconciler");
        assertThatThrownBy(() -> gs.resolve(reconciler, settled.id(), "matched ones are not resolved")).isInstanceOf(Errors.Conflict.class);

        // a mismatched amount: accepted for the amount paid, only when another person approves
        var other = finalizedBill(today, today.plusDays(30));
        var link2 = Actors.as(officer, () -> online.create(other.id(), "SIMULATED"));
        gateway.pay(link2.providerRef(), new BigDecimal("1.00"));
        online.reconcile();
        assertThat(Actors.as(officer, () -> online.forBill(other.id())).get(0).status()).isEqualTo("MISMATCH");
        assertThatThrownBy(() -> Actors.as(officer, () -> online.resolve(link2.id(), "VOID", "no payment to void"))).isInstanceOf(Errors.Conflict.class);
        var accepting = Actors.as(officer, () -> online.resolve(link2.id(), "ACCEPT", "Customer paid part; the rest stays on the bill (synthetic)"));
        assertThat(accepting.pendingAction()).isEqualTo("ACCEPT");
        var action2 = jdbc.sql("SELECT a.public_id FROM bill.gateway_action a JOIN bill.payment_intent i ON i.id = a.intent_id WHERE i.public_id = :id")
                .param("id", link2.id()).query(UUID.class).single();
        assertThatThrownBy(() -> wf.approve(OnlinePayments.RESOLUTION_WORKFLOW, action2, officer)).isInstanceOf(DomainException.class);
        wf.approve(OnlinePayments.RESOLUTION_WORKFLOW, action2, supervisor);
        var accepted = Actors.as(officer, () -> online.forBill(other.id())).get(0);
        assertThat(accepted.status()).isEqualTo("PAID");
        assertThat(accepted.resolution()).isEqualTo("ACCEPT");
        assertThat(Actors.as(officer, () -> bills.get(other.id())).paid()).isEqualByComparingTo("1.00");
        assertThat(Actors.as(officer, () -> online.actions())).filteredOn(a -> a.id().equals(action2)).singleElement().satisfies(a -> {
            assertThat(a.status()).isEqualTo("DONE");
            assertThat(a.requestedBy()).isEqualTo("Billing Officer");
            assertThat(a.decidedBy()).isEqualTo("Billing Supervisor");
            assertThat(a.decidedAt()).isNotNull();
        });

        // another one written off: nothing recorded
        var third = finalizedBill(today, today.plusDays(30));
        var link3 = Actors.as(officer, () -> online.create(third.id(), "SIMULATED"));
        gateway.pay(link3.providerRef(), new BigDecimal("2.00"));
        online.reconcile();
        Actors.as(officer, () -> online.resolve(link3.id(), "WRITE_OFF", "Test payment by the gateway's support team (synthetic)"));
        var action3 = jdbc.sql("SELECT a.public_id FROM bill.gateway_action a JOIN bill.payment_intent i ON i.id = a.intent_id WHERE i.public_id = :id")
                .param("id", link3.id()).query(UUID.class).single();
        wf.approve(OnlinePayments.RESOLUTION_WORKFLOW, action3, supervisor);
        assertThat(Actors.as(officer, () -> online.forBill(third.id())).get(0).status()).isEqualTo("WRITTEN_OFF");
        assertThat(Actors.as(officer, () -> bills.get(third.id())).paid()).isEqualByComparingTo("0");

        // a chargeback found by the polling of paid links: held as reversed until the payment is voided with approval
        gateway.chargeback(link.providerRef());
        online.reconcile();
        assertThat(Actors.as(officer, () -> online.exceptions())).anySatisfy(x -> {
            assertThat(x.id()).isEqualTo(link.id());
            assertThat(x.status()).isEqualTo("REVERSED");
        });
        Actors.as(officer, () -> online.resolve(link.id(), "VOID", "Card holder disputed the payment (synthetic)"));
        var action1 = jdbc.sql("""
                SELECT a.public_id FROM bill.gateway_action a JOIN bill.payment_intent i ON i.id = a.intent_id WHERE i.public_id = :id AND a.action = 'VOID'""")
                .param("id", link.id()).query(UUID.class).single();
        wf.approve(OnlinePayments.RESOLUTION_WORKFLOW, action1, supervisor);
        assertThat(jdbc.sql("SELECT status FROM bill.payment WHERE reference_no = :r").param("r", "SIMULATED " + link.providerRef()).query(String.class)
                .single()).isEqualTo("VOIDED");
        assertThat(Actors.as(officer, () -> online.exceptions())).noneSatisfy(x -> assertThat(x.id()).isEqualTo(link.id()));
    }

    /**
     * TOR 16.4, 16.5: a long narrative with paragraphs; collection instructions from the bill, the customer or PCSO's
     * default, fixed at finalization; an issued bill's wording revised with a reason and reprinted as a revised copy;
     * a replacement bill printed with the bill it corrects.
     */
    @Test
    @Tag("TOR-16.4")
    @Tag("TOR-16.5")
    void billWordingInstructionsRevisionsAndReprints() throws Exception {
        synchronized (BillingIT.class) {
            if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(Bill.COLLECTION_KEY, today).filter(v -> v.versionId() != null).isEmpty()) {
                new ConfigTestSupport(ctx).approved(maker, checker, Bill.COLLECTION_KEY, "Pay at the cashier (synthetic default)", AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM doc.template_version WHERE document_type = 'BILLING_STATEMENT' AND status = 'APPROVED'").query(Long.class).single() == 0) {
                var fx = new IdentityFixtures(ctx);
                fx.activeGrant(maker, "CONFIG_MAKER");
                fx.activeGrant(checker, "CONFIG_APPROVER");
                new ph.gov.pcso.fas.documents.internal.DocumentFixtures(ctx).approved(maker, checker, "BILLING_STATEMENT", "Billing statement (test)",
                        java.nio.file.Files.readString(ph.gov.pcso.fas.documents.internal.DocumentFixtures.SAMPLES.resolve("BILLING_STATEMENT.html")), "test");
            }
        }
        var line = line("ITEM", "PRINCIPAL", "RENT", "Function hall", "1", "15000.00", null, null);
        var narrative = "Paragraph one of the services.\n\n" + "x".repeat(5000);
        // a narrative longer than the old 4,000 characters is kept; one over 20,000 is refused
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, today, today.plusDays(30), "Venue " + sfx,
                List.of(line), null, null, null, narrative, null, null)));
        assertThat(draft.narrative()).hasSize(narrative.length());
        assertThat(draft.collectionInstructionsSource()).isEqualTo("DEFAULT");
        assertThatThrownBy(() -> Actors.as(officer, () -> bills.setNarrative(draft.id(), "y".repeat(20_001)))).hasMessageContaining("20,000");
        // the customer's own instructions win over the default; the bill's own over both; finalizing fixes them on the bill
        var c = Actors.as(officer, () -> master.customers("C" + sfx)).getFirst();
        Actors.as(officer, () -> master.saveCustomer(c.id(), new MasterService.CustomerInput(c.customerNo(), c.name(), c.tin(), c.address(), c.email(), c.phone(),
                c.customerType(), true, "Deposit to the synthetic bank account")));
        assertThat(Actors.as(officer, () -> bills.get(draft.id())).collectionInstructions()).isEqualTo("Deposit to the synthetic bank account");
        var issued = Actors.as(officer, () -> bills.finalizeBill(draft.id()));
        assertThat(issued.collectionInstructionsSource()).isEqualTo("BILL");
        Actors.as(officer, () -> master.saveCustomer(c.id(), new MasterService.CustomerInput(c.customerNo(), c.name(), c.tin(), c.address(), c.email(), c.phone(),
                c.customerType(), true, "Changed later")));
        assertThat(Actors.as(officer, () -> bills.get(draft.id())).collectionInstructions()).isEqualTo("Deposit to the synthetic bank account");

        // the first print is the original; the next a reprint; paragraphs are kept (pre-wrap) and instructions printed
        var first = Actors.as(officer, () -> ph.gov.pcso.fas.documents.internal.DocumentPrinting.print(ctx, "BILLING_STATEMENT", issued.id().toString(), Map.of()));
        assertThat(first).contains("ORIGINAL").contains(issued.billNo()).contains("Paragraph one of the services.").contains("Deposit to the synthetic bank account")
                .contains("pre-wrap").doesNotContain("REVISED COPY");
        assertThat(Actors.as(officer, () -> ph.gov.pcso.fas.documents.internal.DocumentPrinting.print(ctx, "BILLING_STATEMENT", issued.id().toString(), Map.of())))
                .contains("REPRINT — COPY 2");

        // revising the wording: a reason, a change, kept with before and after; a draft is not revised this way
        assertThatThrownBy(() -> Actors.as(officer, () -> bills.revise(issued.id(), issued.particulars(), issued.narrative(), issued.collectionInstructions(), "no-op")))
                .hasMessageContaining("Nothing was changed");
        var revised = Actors.as(officer, () -> bills.revise(issued.id(), "Venue " + sfx + ", corrected", issued.narrative(), "Pay at the cashier only", "Wrong venue name"));
        assertThat(revised.revisionNo()).isEqualTo(1);
        assertThat(revised.total()).isEqualByComparingTo(issued.total());
        var history = Actors.as(officer, () -> bills.revisions(issued.id()));
        assertThat(history).singleElement().satisfies(r -> {
            assertThat(r.reason()).isEqualTo("Wrong venue name");
            assertThat(r.before().get("particulars")).isEqualTo("Venue " + sfx);
            assertThat(r.after().get("collectionInstructions")).isEqualTo("Pay at the cashier only");
        });
        assertThat(Actors.as(officer, () -> ph.gov.pcso.fas.documents.internal.DocumentPrinting.print(ctx, "BILLING_STATEMENT", issued.id().toString(), Map.of())))
                .contains("REVISED COPY — REVISION 1").contains("Wrong venue name").contains("Pay at the cashier only").contains("REPRINT — COPY 3");
        var other = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, today, today.plusDays(30), "Draft " + sfx, List.of(line))));
        assertThatThrownBy(() -> Actors.as(officer, () -> bills.revise(other.id(), "Changed", null, null, "draft"))).hasMessageContaining("issued bill");
        assertThat(Actors.as(officer, () -> ph.gov.pcso.fas.documents.internal.DocumentPrinting.print(ctx, "BILLING_STATEMENT", other.id().toString(), Map.of())))
                .contains("DRAFT — NOT FINALIZED");

        // a correction: the replacement prints the bill it corrects once the original's cancellation is approved
        var correction = Actors.as(officer, () -> statements.correct(issued.id(), "Wrong rate"));
        wf.approve(Bill.CANCEL_WORKFLOW, "BILL:" + issued.id(), supervisor);
        var replacement = Actors.as(officer, () -> bills.finalizeBill(correction.id()));
        assertThat(Actors.as(officer, () -> ph.gov.pcso.fas.documents.internal.DocumentPrinting.print(ctx, "BILLING_STATEMENT", replacement.id().toString(), Map.of())))
                .contains("corrects and replaces bill " + issued.billNo());
        assertThat(Actors.as(officer, () -> ph.gov.pcso.fas.documents.internal.DocumentPrinting.print(ctx, "BILLING_STATEMENT", issued.id().toString(), Map.of())))
                .contains("CANCELLED").contains("Replaced by bill " + replacement.billNo());
    }

    /** SEC-XBRANCH-BILL-01 (Inc 165, TOR 1.6): a branch billing officer lists and opens its own office's bills only; another office's bill is not found. */
    @Test
    @org.junit.jupiter.api.Tag("TOR-1.6")
    void aBranchSeesItsOwnBillsOnly() {
        var fx = new IdentityFixtures(ctx);
        var chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        var other = new OrgFixtures(ctx).unit(chief, "BM" + sfx, AccountingFixtures.EPOCH);
        var mine = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", office, today, today.plusDays(30), "Mine " + sfx,
                List.of(line("ITEM", "PRINCIPAL", "RENT", "Rent", "1", "100.00", null, null)))));
        var theirs = Actors.as(officer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", other, today, today.plusDays(30), "Theirs " + sfx,
                List.of(line("ITEM", "PRINCIPAL", "RENT", "Rent", "1", "200.00", null, null)))));
        var branchOfficer = fx.user("Branch Billing Officer");
        fx.activeGrant(branchOfficer, "BILLING_OFFICER", ctx.getBean(ph.gov.pcso.fas.identity.OrgScopeResolver.class).idOf(office).orElseThrow(), true);
        assertThat(Actors.as(branchOfficer, () -> bills.list(customer, null))).extracting(BillService.BillView::id).contains(mine.id()).doesNotContain(theirs.id());
        assertThat(Actors.as(officer, () -> bills.list(customer, null))).extracting(BillService.BillView::id).contains(mine.id(), theirs.id());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Actors.as(branchOfficer, () -> bills.get(theirs.id())))
                .isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.NotFound.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Actors.as(branchOfficer, () -> bills.create(new BillService.BillInput(customer, "OPERATING", other,
                today, today.plusDays(30), "Not mine " + sfx, List.of(line("ITEM", "PRINCIPAL", "RENT", "Rent", "1", "1.00", null, null))))))
                .isInstanceOf(ph.gov.pcso.fas.shared.error.Errors.Forbidden.class);
    }
}
