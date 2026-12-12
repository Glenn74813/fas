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
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.documents.internal.DocumentFixtures;
import ph.gov.pcso.fas.documents.internal.DocumentPrinting;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Statements of account (TOR 16.2, 16.3) on SQL Server: the period's activity with a running balance from the balance
 * brought forward (bills, payments, a voided payment, a credit note, a cancelled bill), open items and aging, the
 * accounts of a grouped customer, the department filter (internal customers of an office and its sub-offices, and the
 * bills its offices raised), delinquent only, the agreement with the customers' receivable subledger, and printing
 * through the ACCOUNT_STATEMENT and EMPLOYEE_ADVANCE_STATEMENT templates. Customers and amounts are synthetic.
 */
@Tag("TOR-16.2")
@Tag("TOR-16.3")
class AccountStatementsIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    MasterService master;
    @Autowired
    BillService bills;
    @Autowired
    PaymentService payments;
    @Autowired
    AdjustmentNoteService notes;
    @Autowired
    BillingStatements statements;
    @Autowired
    BillingReceivableSubledger subledger;
    @Autowired
    JdbcClient jdbc;

    long officer, supervisor, maker, checker;
    String sfx;
    UUID dept, sub, other;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() throws Exception {
        var fx = new IdentityFixtures(ctx);
        officer = user(fx, "Billing Officer", "BILLING_OFFICER");
        fx.activeGrant(officer, "AR_ACCOUNTANT");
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
            for (var s : List.of(new String[] {AdjustmentNoteService.CREDIT_SERIES, "CN"}, new String[] {AdjustmentNoteService.DEBIT_SERIES, "DN"})) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s[0]).query(Long.class).single() == 0) {
                    cfg.series(maker, checker, s[0], s[0], s[0], List.of("FUND"), s[1] + "-{FUND}-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
                }
            }
            if (ctx.getBean(ph.gov.pcso.fas.systemconfiguration.ConfigLookup.class).effective(Bill.COLLECTION_KEY, today).filter(v -> v.versionId() != null).isEmpty()) {
                cfg.approved(maker, checker, Bill.COLLECTION_KEY, "Pay at the cashier (synthetic default)", AccountingFixtures.EPOCH);
            }
            for (var type : List.of(AccountStatementDocuments.TYPE, "EMPLOYEE_ADVANCE_STATEMENT")) {
                if (jdbc.sql("SELECT COUNT(*) FROM doc.template_version WHERE document_type = :t AND status = 'APPROVED'").param("t", type).query(Long.class)
                        .single() == 0) {
                    new DocumentFixtures(ctx).approved(maker, checker, type, type + " (test)",
                            java.nio.file.Files.readString(DocumentFixtures.SAMPLES.resolve(type + ".html")), "test");
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        var org = new OrgFixtures(ctx);
        dept = org.unit(chief, "SD" + sfx, AccountingFixtures.EPOCH);
        sub = org.child(chief, "SS" + sfx, dept, AccountingFixtures.EPOCH);
        other = org.unit(chief, "SO" + sfx, AccountingFixtures.EPOCH);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private UUID customer(String no, String name) {
        return Actors.as(officer, () -> master.saveCustomer(null, new MasterService.CustomerInput(no, name, "123-456-789-000", "5 Test Road, Mandaluyong",
                null, null, "CORPORATION", true))).id();
    }

    private BillService.BillView bill(UUID who, UUID office, LocalDate date, LocalDate due, String amount) {
        var draft = Actors.as(officer, () -> bills.create(new BillService.BillInput(who, "OPERATING", office, date, due, "Space rental " + sfx,
                List.of(new BillService.LineInput("ITEM", "PRINCIPAL", "RENT", "Rent", BigDecimal.ONE, new BigDecimal(amount), null, null)))));
        return Actors.as(officer, () -> bills.finalizeBill(draft.id()));
    }

    private PaymentService.PaymentView pay(UUID who, LocalDate date, String amount, UUID bill) {
        return Actors.as(officer, () -> payments.record(new PaymentService.PaymentInput(who, date, "BANK_TRANSFER", "TRF-" + sfx + "-" + amount,
                new BigDecimal(amount), "OPERATING", other, List.of(bill), List.of("PENALTY", "INTEREST", "PRINCIPAL"), null)));
    }

    private List<AccountStatements.Statement> run(AccountStatements.Query q) {
        return Actors.as(officer, () -> statements.statements(q));
    }

    @Test
    void periodActivityRunningBalanceAgingAccountsDepartmentsAndPrinting() {
        var parent = customer("SP" + sfx, "Synthetic Group " + sfx);
        var account = customer("SA" + sfx, "Synthetic Group " + sfx + " (branch)");
        Actors.as(officer, () -> {
            statements.groupAccount(account, parent);
            return null;
        });
        var internal = Actors.as(officer, () -> statements.internalCustomer(new BillingStatements.InternalInput("SI" + sfx, null, sub))).id();

        // before the period: two bills; in it: a bill, a payment, a bill cancelled, a payment voided and a credit note
        var b1 = bill(parent, other, today.minusDays(75), today.minusDays(65), "1000.00");
        var b2 = bill(account, dept, today.minusDays(40), today.minusDays(35), "2000.00");
        var b3 = bill(account, other, today.minusDays(5), today.plusDays(25), "500.00");
        pay(account, today.minusDays(3), "800.00", b2.id());
        var b4 = bill(parent, other, today, today.plusDays(30), "300.00");
        Actors.as(officer, () -> bills.requestCancel(b4.id(), "Billed to the wrong customer"));
        wf.approve(Bill.CANCEL_WORKFLOW, "BILL:" + b4.id(), supervisor);
        var bounced = pay(account, today, "50.00", b3.id());
        Actors.as(officer, () -> payments.requestVoid(bounced.id(), "Transfer reversed by the bank"));
        wf.approve(Bill.CANCEL_WORKFLOW, "PAYMENT:" + bounced.id(), supervisor);
        var note = Actors.as(officer, () -> notes.request(new AdjustmentNoteService.NoteInput("CREDIT", b1.id(), new BigDecimal("100.00"), "Overbilled area")));
        wf.approve(AdjustmentNoteService.WORKFLOW, note.id().toString(), supervisor);
        bill(internal, other, today.minusDays(15), today.minusDays(12), "700.00");

        var from = today.minusDays(20);
        var st = run(new AccountStatements.Query(parent, null, null, null, null, false, null, from, today, true)).getFirst();
        assertThat(st.openingBalance()).isEqualByComparingTo("3000.00");
        assertThat(st.activity()).extracting(AccountStatements.Activity::kind)
                .containsExactly("Bill", "Payment", "Bill", "Payment", "Credit note", "Bill cancelled", "Payment voided");
        assertThat(st.activity()).extracting(a -> a.balance().toPlainString())
                .containsExactly("3500.00", "2700.00", "3000.00", "2950.00", "2850.00", "2550.00", "2600.00");
        assertThat(st.totalCharges()).isEqualByComparingTo("850.00");
        assertThat(st.totalCredits()).isEqualByComparingTo("1250.00");
        assertThat(st.closingBalance()).isEqualByComparingTo("2600.00");
        assertThat(st.openBills()).extracting(AccountStatements.OpenBill::billNo).containsExactly(b1.billNo(), b2.billNo(), b3.billNo());
        assertThat(st.openBills()).extracting(b -> b.balance().toPlainString()).containsExactly("900.00", "1200.00", "500.00");
        assertThat(st.aging().current()).isEqualByComparingTo("500.00");
        assertThat(st.aging().days31to60()).isEqualByComparingTo("1200.00");
        assertThat(st.aging().days61to90()).isEqualByComparingTo("900.00");
        assertThat(st.aging().total()).isEqualByComparingTo(st.closingBalance());
        assertThat(st.overdue()).isEqualByComparingTo("2100.00");
        assertThat(st.collectionInstructions()).isNotBlank();
        // TOR 16.3: each account with its own figures
        assertThat(st.accounts()).extracting(AccountStatements.AccountTotal::customerNo).containsExactly("SP" + sfx, "SA" + sfx);
        assertThat(st.accounts()).extracting(a -> a.balance().toPlainString()).containsExactly("900.00", "1700.00");
        assertThat(st.accounts().get(1).charges()).isEqualByComparingTo("550.00");
        assertThat(st.accounts().get(1).credits()).isEqualByComparingTo("850.00");
        // the period defaults to the month of the statement date; it cannot start after it
        assertThat(run(new AccountStatements.Query(parent, null, null, null, null, false, null, null, today, true)).getFirst().from())
                .isEqualTo(today.withDayOfMonth(1));
        assertThatThrownBy(() -> run(new AccountStatements.Query(parent, null, null, null, null, false, null, today.plusDays(1), today, true)))
                .isInstanceOf(Errors.RuleViolation.class);

        // TOR 16.2(b): a department with a customer range: its sub-office's internal customer (all bills), the bills it raised for others
        var byDept = run(new AccountStatements.Query(null, "SA" + sfx, "SI" + sfx, null, dept, false, null, from, today, false));
        assertThat(byDept).extracting(AccountStatements.Statement::customerNo).containsExactly("SA" + sfx, "SI" + sfx);
        assertThat(byDept.get(0).openBills()).extracting(AccountStatements.OpenBill::billNo).containsExactly(b2.billNo());
        assertThat(byDept.get(1).closingBalance()).isEqualByComparingTo("700.00");
        assertThat(byDept.get(1).aging().days1to30()).isEqualByComparingTo("700.00");
        assertThat(byDept.get(1).internalOffice()).isNotNull();
        assertThat(run(new AccountStatements.Query(null, null, null, null, sub, false, null, from, today, false)))
                .extracting(AccountStatements.Statement::customerNo).containsExactly("SI" + sfx);
        // what a department covers is a choice (CL-113): its own accounts only, or only the bills it raised
        assertThat(run(new AccountStatements.Query(null, "SA" + sfx, "SI" + sfx, null, dept, false, null, from, today, false, "INTERNAL")))
                .extracting(AccountStatements.Statement::customerNo).containsExactly("SI" + sfx);
        assertThat(run(new AccountStatements.Query(null, "SA" + sfx, "SI" + sfx, null, dept, false, null, from, today, false, "RAISED")))
                .extracting(AccountStatements.Statement::customerNo).contains("SA" + sfx);
        assertThatThrownBy(() -> run(new AccountStatements.Query(null, null, null, null, dept, false, null, from, today, false, "OTHER")))
                .isInstanceOf(Errors.RuleViolation.class);

        // TOR 16.2(d): delinquent by at least so many days
        assertThat(run(new AccountStatements.Query(parent, null, null, null, null, true, 60, from, today, true))).hasSize(1);
        assertThat(run(new AccountStatements.Query(parent, null, null, null, null, true, 70, from, today, true))).isEmpty();

        // the closing balances of all customers agree with the customers' receivable subledger
        var all = run(new AccountStatements.Query(null, null, null, null, null, false, null, today, today, false));
        var statementTotal = all.stream().map(AccountStatements.Statement::closingBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        var ledgerTotal = subledger.balances(today).stream().map(b -> b.amount()).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(statementTotal).isEqualByComparingTo(ledgerTotal);

        // printed through the approved template: an original, then a reprint; a batch of the department's customers
        var ref = parent + "@" + today;
        var params = Map.of("from", from.toString());
        var first = Actors.as(officer, () -> DocumentPrinting.print(ctx, AccountStatementDocuments.TYPE, ref, params));
        assertThat(first).contains("STATEMENT OF ACCOUNT", "ORIGINAL", "Synthetic Group " + sfx, "2,600.00", "3,000.00", "REMITTANCE STUB", b1.billNo(),
                "Accounts consolidated in this statement");
        assertThat(Actors.as(officer, () -> DocumentPrinting.print(ctx, AccountStatementDocuments.TYPE, ref, params))).contains("REPRINT — COPY 2");
        var batch = Actors.as(officer, () -> DocumentPrinting.print(ctx, AccountStatementDocuments.TYPE, "batch@" + today,
                Map.of("from", from.toString(), "departmentId", dept.toString(), "customerFrom", "SA" + sfx, "customerTo", "SI" + sfx)));
        assertThat(batch).contains("SA" + sfx, "SI" + sfx).doesNotContain("SP" + sfx);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM doc.print_log WHERE document_type = :t AND document_ref = :r").param("t", AccountStatementDocuments.TYPE)
                .param("r", ref).query(Long.class).single()).isEqualTo(2);

        // TOR 16.2(a): the employees' overdue cash advance statement prints through its template
        assertThat(Actors.as(officer, () -> DocumentPrinting.print(ctx, "EMPLOYEE_ADVANCE_STATEMENT", "batch@" + today, Map.of())))
                .contains("STATEMENT OF OVERDUE CASH ADVANCES");
    }

    /** TOR 16.2, CL-079: statements e-mailed to the customers on record; one customer to another address; each kept with its outcome. */
    @Test
    void statementsAreEmailedAndKept() {
        var withMail = Actors.as(officer, () -> master.saveCustomer(null, new MasterService.CustomerInput("SM" + sfx, "Synthetic Mailed " + sfx,
                "123-456-789-000", "5 Test Road", "billing-" + sfx + "@example.test", null, "CORPORATION", true))).id();
        var noMail = customer("SN" + sfx, "Synthetic Unmailed " + sfx);
        var b = bill(withMail, other, today.minusDays(40), today.minusDays(10), "1200.00");
        bill(noMail, other, today.minusDays(40), today.minusDays(10), "300.00");
        var mail = ctx.getBean(AccountStatementMail.class);
        var run = Actors.as(officer, () -> mail.send(new AccountStatements.Query(null, "SM" + sfx, "SN" + sfx, null, null, false, null, null, today, false),
                null));
        assertThat(run.sent()).isEqualTo(1);
        assertThat(run.skipped()).isEqualTo(1);
        assertThat(run.results()).extracting(AccountStatementMail.MailResult::status).containsExactly("SENT", "SKIPPED");
        // one customer, to an address given now
        var one = Actors.as(officer, () -> mail.send(new AccountStatements.Query(noMail, null, null, null, null, false, null, null, today, true),
                "accounts-" + sfx + "@example.test"));
        assertThat(one.sent()).isEqualTo(1);
        assertThatThrownBy(() -> Actors.as(officer, () -> mail.send(new AccountStatements.Query(null, "SM" + sfx, "SN" + sfx, null, null, false, null, null,
                today, false), "x@example.test"))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(officer, () -> mail.send(new AccountStatements.Query(noMail, null, null, null, null, false, null, null, today,
                true), "not-an-address"))).isInstanceOf(Errors.RuleViolation.class);
        var kept = Actors.as(officer, () -> mail.sent(withMail));
        assertThat(kept).singleElement().satisfies(m -> {
            assertThat(m.status()).isEqualTo("SENT");
            assertThat(m.closingBalance()).isEqualByComparingTo("1200.00");
            assertThat(m.overdue()).isEqualByComparingTo("1200.00");
        });
        // the e-mail's text carries the figures, the unpaid bill and the aging
        var st = run(new AccountStatements.Query(withMail, null, null, null, null, false, null, null, today, true)).getFirst();
        var text = AccountStatementMail.body("PCSO", st);
        assertThat(text).contains("Synthetic Mailed " + sfx, b.billNo(), "1,200.00", "Aging:", "10 days overdue");
    }

    /** Monthly run (placeholder in force: the 5th): last month's statement to each customer with a balance and an address, once. */
    @Test
    void statementsGoOutMonthlyOnTheDaySet() {
        var withMail = Actors.as(officer, () -> master.saveCustomer(null, new MasterService.CustomerInput("MM" + sfx, "Synthetic Monthly " + sfx,
                "123-456-789-000", "5 Test Road", "monthly-" + sfx + "@example.test", null, "CORPORATION", true))).id();
        bill(withMail, other, today.minusDays(40), today.minusDays(10), "700.00");
        var mail = ctx.getBean(AccountStatementMail.class);
        var fifth = today.plusMonths(1).withDayOfMonth(5);
        assertThat(mail.monthly(fifth.plusDays(1))).isEqualTo(-1); // not the day
        assertThat(mail.monthly(fifth)).isPositive();
        assertThat(mail.monthly(fifth)).isZero(); // once a month
        assertThat(Actors.as(officer, () -> mail.sent(withMail))).singleElement().satisfies(m -> {
            assertThat(m.status()).isEqualTo("SENT");
            assertThat(m.closingBalance()).isEqualByComparingTo("700.00");
            assertThat(m.asOf()).isEqualTo(fifth.withDayOfMonth(1).minusDays(1));
        });
    }

    /** The earlier query form (the bill's confirmation letter and the billing office filter) still works. */
    @Test
    void theEarlierQueryFormStillStatesOneCustomer() {
        var c = customer("SL" + sfx, "Synthetic Lessee " + sfx);
        var b = bill(c, other, today.minusDays(10), today.minusDays(2), "400.00");
        var st = Actors.as(officer, () -> statements.statements(new BillingStatements.StatementQuery(c, null, null, other, false, null, today, false)));
        assertThat(st).singleElement().satisfies(s -> {
            assertThat(s.balance()).isEqualByComparingTo("400.00");
            assertThat(s.openBills()).extracting(AccountStatements.OpenBill::billNo).containsExactly(b.billNo());
            assertThat(s.aging().days1to30()).isEqualByComparingTo("400.00");
        });
    }
}
