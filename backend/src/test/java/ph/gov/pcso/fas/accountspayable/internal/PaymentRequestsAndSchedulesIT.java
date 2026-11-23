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
 * Requests for Payment into vouchers (TOR 13.1, 13.5) and the schedules of prepaid and accrued expenses (TOR 13.8(3))
 * on SQL Server. The schedules' months are in 2194, used by no other test; settlements use vouchers of this year.
 */
@Tag("TOR-13.1")
@Tag("TOR-13.8")
class PaymentRequestsAndSchedulesIT extends SqlServerIntegrationTest {

    static final int YEAR = 2194;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    PaymentRequestService requests;
    @Autowired
    ExpenseScheduleService schedules;
    @Autowired
    VoucherService vouchers;
    @Autowired
    JdbcClient jdbc;

    long requisitioner, otherRequisitioner, clerk, manager, chief, controller, accountant;
    String sfx, expense, prepaid, accrued, apControl;
    UUID office, supplier;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        requisitioner = user(fx, "Requisitioner", "REQUISITIONER");
        otherRequisitioner = user(fx, "Other Requisitioner", "REQUISITIONER");
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        manager = user(fx, "Department Manager", "AP_DEPARTMENT_MANAGER");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        accountant = user(fx, "Accountant", "ACCOUNTANT");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (PaymentRequestsAndSchedulesIT.class) {
            for (var y : List.of(today.getYear(), YEAR)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
            var cfg = new ConfigTestSupport(ctx);
            var maker = user(fx, "Config Maker", "CONFIG_MAKER");
            var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
            for (var s : List.of("PAYMENT_REQUEST", "DISBURSEMENT_VOUCHER")) {
                if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = :c").param("c", s).query(Long.class).single() == 0) {
                    cfg.series(maker, checker, s, s, s, List.of("FUND"), (s.equals("PAYMENT_REQUEST") ? "RFP" : "DV") + "-{FUND}-{YYYY}-{SEQ:5}",
                            AccountingFixtures.EPOCH);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        office = new OrgFixtures(ctx).unit(chief, "RQ" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5R" + sfx, "EXPENSE", null, true, false, null);
        prepaid = acct.account(controller, "1R" + sfx, "ASSET", null, true, false, null);
        accrued = acct.account(controller, "2R" + sfx, "LIABILITY", null, true, false, null);
        apControl = acct.account(controller, "2Q" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,RQ" + sfx + "," + expense + ",100000.00\n"
                + today.getYear() + ",OPERATING,RQ" + sfx + "," + accrued + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "rq" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        supplier = new SupplierFixtures(ctx).supplier(user(fx, "Supplier Admin", "SUPPLIER_ADMIN"), user(fx, "Supplier Approver", "SUPPLIER_APPROVER"),
                "RS" + sfx, "Request Supplier " + sfx, "5" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        wf = new WorkflowFixtures(ctx);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private PaymentRequestService.RequestInput request(String... amounts) {
        var lines = new java.util.ArrayList<PaymentRequestService.LineInput>();
        for (var a : amounts) {
            lines.add(new PaymentRequestService.LineInput(expense, "Venue rental", "3 days x " + new BigDecimal(a).divide(BigDecimal.valueOf(3)).stripTrailingZeros().toPlainString(), new BigDecimal(a)));
        }
        var total = lines.stream().map(PaymentRequestService.LineInput::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PaymentRequestService.RequestInput("OPERATING", office, supplier, today, "Seminar venue (synthetic)", null, lines,
                List.of(new PaymentRequestService.BillingInput("SOA-" + sfx, today, total, null)));
    }

    @Test
    void anApprovedRequestForPaymentBecomesAVoucherAndIsFreedIfTheVoucherIsCancelled() {
        // the requester encodes computed amounts and how they were computed (TOR 13.5)
        var r = Actors.as(requisitioner, () -> requests.create(request("4500.00", "300.00")));
        assertThat(r.status()).isEqualTo("DRAFT");
        assertThat(r.totalAmount()).isEqualByComparingTo("4800.00");
        assertThat(r.lines().getFirst().computation()).isEqualTo("3 days x 1500");
        // billings must add up to the charges
        var bad = new PaymentRequestService.RequestInput("OPERATING", office, supplier, today, "x", null, request("300.00").lines(),
                List.of(new PaymentRequestService.BillingInput("SOA", today, new BigDecimal("99.00"), null)));
        assertThatThrownBy(() -> Actors.as(requisitioner, () -> requests.create(bad))).isInstanceOf(Errors.RuleViolation.class);

        // TOR 13.1: the scanned documents are required
        assertThatThrownBy(() -> Actors.as(requisitioner, () -> requests.submit(r.id()))).isInstanceOf(Errors.RuleViolation.class)
                .satisfies(e -> assertThat(((Errors.RuleViolation) e).violations()).extracting(v -> v.field()).containsExactly("attachments"));
        Actors.as(requisitioner, () -> {
            try {
                return requests.attach(r.id(), "soa.txt", new ByteArrayInputStream("Synthetic statement of account".getBytes(StandardCharsets.UTF_8)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
        // only the requester changes or submits it
        assertThatThrownBy(() -> Actors.as(otherRequisitioner, () -> requests.submit(r.id()))).isInstanceOf(Errors.Forbidden.class);
        var submitted = Actors.as(requisitioner, () -> requests.submit(r.id()));
        assertThat(submitted.status()).isEqualTo("PENDING_APPROVAL");
        assertThat(submitted.rfpNo()).startsWith("RFP-OPERATING-");
        assertThat(submitted.attachments()).extracting(PaymentRequestService.FileView::fileName).containsExactly("soa.txt");

        // others' requests are not visible to a requisitioner; AP sees them all
        assertThatThrownBy(() -> Actors.as(otherRequisitioner, () -> requests.get(r.id()))).isInstanceOf(Errors.NotFound.class);
        assertThat(Actors.as(otherRequisitioner, () -> requests.list(null))).extracting(PaymentRequestService.RequestView::id).doesNotContain(r.id());
        assertThat(Actors.as(clerk, () -> requests.list("PENDING_APPROVAL"))).extracting(PaymentRequestService.RequestView::id).contains(r.id());
        assertThatThrownBy(() -> Actors.as(clerk, () -> requests.prepareVoucher(r.id(), today))).isInstanceOf(Errors.Conflict.class);

        wf.approve(PaymentRequestService.WORKFLOW, r.id(), manager);
        var vouchered = Actors.as(clerk, () -> requests.prepareVoucher(r.id(), today));
        assertThat(vouchered.status()).isEqualTo("VOUCHERED");
        var dv = Actors.as(clerk, () -> vouchers.get(vouchered.dvId()));
        assertThat(dv.status()).isEqualTo("DRAFT");
        assertThat(dv.grossAmount()).isEqualByComparingTo("4800.00");
        assertThat(dv.particulars()).startsWith("RFP " + submitted.rfpNo());
        assertThat(dv.lines()).extracting(VoucherService.LineView::description).first().asString().contains("3 days x 1500");
        assertThat(dv.billings()).extracting(VoucherService.BillingInput::invoiceNo).containsExactly("SOA-" + sfx);
        assertThatThrownBy(() -> Actors.as(clerk, () -> requests.prepareVoucher(r.id(), today))).isInstanceOf(Errors.Conflict.class);

        // the voucher is cancelled: the request can be vouchered again
        Actors.as(clerk, () -> vouchers.cancelDraft(vouchered.dvId(), "Wrong date"));
        assertThat(Actors.as(clerk, () -> requests.get(r.id())).status()).isEqualTo("APPROVED");
        assertThat(Actors.as(clerk, () -> requests.prepareVoucher(r.id(), today)).status()).isEqualTo("VOUCHERED");
    }

    @Test
    void aRequestThatIsReturnedGoesBackToItsRequesterWithItsNumber() {
        var r = Actors.as(requisitioner, () -> requests.create(request("900.00")));
        Actors.as(requisitioner, () -> {
            try {
                return requests.attach(r.id(), "quote.txt", new ByteArrayInputStream("Synthetic".getBytes(StandardCharsets.UTF_8)));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
        var no = Actors.as(requisitioner, () -> requests.submit(r.id())).rfpNo();
        wf.reject(PaymentRequestService.WORKFLOW, r.id(), manager, "Not budgeted");
        var rejected = Actors.as(requisitioner, () -> requests.get(r.id()));
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.decisionReason()).isEqualTo("Not budgeted");
        assertThat(rejected.rfpNo()).isEqualTo(no);
    }

    @Test
    void monthlyAmountsSplitEvenlyWithTheRemainderLast() {
        assertThat(ExpenseScheduleService.split(new BigDecimal("1000.00"), 3)).containsExactly(new BigDecimal("333.33"), new BigDecimal("333.33"),
                new BigDecimal("333.34"));
        assertThat(ExpenseScheduleService.split(new BigDecimal("50.00"), 1)).containsExactly(new BigDecimal("50.00"));
    }

    @Test
    void prepaidAndAccruedExpensesAreRecognizedMonthByMonthAndAccrualsSettledByVouchers() {
        // accounts must fit the kind
        assertThatThrownBy(() -> Actors.as(accountant, () -> schedules.create(new ExpenseScheduleService.ScheduleInput("PREPAID", "OPERATING", office, null,
                "Insurance", null, accrued, expense, new BigDecimal("1200.00"), LocalDate.of(YEAR, 1, 15), 12)))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> schedules.create(new ExpenseScheduleService.ScheduleInput("PREPAID", "OPERATING", office, null,
                "Insurance", null, prepaid, expense, new BigDecimal("1200.00"), LocalDate.of(YEAR, 1, 1), 12)))).isInstanceOf(Errors.Forbidden.class);

        // a year's insurance of 1,200 paid in advance, from January
        var p = Actors.as(accountant, () -> schedules.create(new ExpenseScheduleService.ScheduleInput("PREPAID", "OPERATING", office, null,
                "Fire insurance (synthetic)", "POL-" + sfx, prepaid, expense, new BigDecimal("1200.00"), LocalDate.of(YEAR, 1, 15), 12)));
        assertThat(p.status()).isEqualTo("PENDING_APPROVAL");
        assertThat(p.startMonth()).isEqualTo(LocalDate.of(YEAR, 1, 1));
        assertThat(p.lines()).hasSize(12).allSatisfy(l -> assertThat(l.amount()).isEqualByComparingTo("100.00"));
        // nothing posts before approval
        assertThat(Actors.as(accountant, () -> schedules.postDue(LocalDate.of(YEAR, 3, 31))).posted()).isZero();
        wf.approve(ExpenseScheduleService.WORKFLOW, p.id(), chief);

        // services of 600 over two months, not yet billed
        var a = Actors.as(accountant, () -> schedules.create(new ExpenseScheduleService.ScheduleInput("ACCRUED", "OPERATING", office, supplier,
                "Janitorial services (synthetic)", null, accrued, expense, new BigDecimal("600.00"), LocalDate.of(YEAR, 1, 1), 2)));
        wf.approve(ExpenseScheduleService.WORKFLOW, a.id(), chief);

        // the end of March: January to March of the insurance and both months of the services
        var r = Actors.as(accountant, () -> schedules.postDue(LocalDate.of(YEAR, 3, 31)));
        assertThat(r.posted()).isEqualTo(5);
        assertThat(r.amount()).isEqualByComparingTo("900.00");
        assertThat(r.waiting()).isEmpty();
        assertThat(Actors.as(accountant, () -> schedules.postDue(LocalDate.of(YEAR, 3, 31))).posted()).isZero(); // posted once only
        assertThat(gl(expense)).isEqualByComparingTo("900.00");
        assertThat(gl(prepaid)).isEqualByComparingTo("-300.00");
        assertThat(gl(accrued)).isEqualByComparingTo("-600.00");
        assertThat(Actors.as(accountant, () -> schedules.get(a.id())).status()).isEqualTo("COMPLETED");
        var march = Actors.as(accountant, () -> schedules.get(p.id())).lines().get(2);
        assertThat(march.journalId()).isNotNull();
        assertThat(jdbc.sql("SELECT posting_date FROM acct.journal WHERE public_id = :j").param("j", march.journalId()).query(LocalDate.class).single())
                .isEqualTo(LocalDate.of(YEAR, 3, 31));

        // TOR 13.8(3): the schedule as of the end of March
        var report = Actors.as(clerk, () -> schedules.report(LocalDate.of(YEAR, 3, 31), "OPERATING"));
        assertThat(report.prepaid()).filteredOn(x -> x.id().equals(p.id())).singleElement().satisfies(x -> {
            assertThat(x.recognized()).isEqualByComparingTo("300.00");
            assertThat(x.balance()).isEqualByComparingTo("900.00");
            assertThat(x.nextPeriod()).isEqualTo(LocalDate.of(YEAR, 4, 1));
        });
        assertThat(report.accrued()).filteredOn(x -> x.id().equals(a.id())).singleElement().satisfies(x -> {
            assertThat(x.recognized()).isEqualByComparingTo("600.00");
            assertThat(x.balance()).isEqualByComparingTo("600.00");
        });

        // the supplier bills it: a voucher charged to the accrued liability settles the accrual
        var dv = Actors.as(clerk, () -> vouchers.create(new VoucherService.VoucherInput("OPERATING", office, supplier, today, "Janitorial services billed",
                List.of(new VoucherService.BillingInput("JS-" + sfx, today, new BigDecimal("600.00"), null)),
                List.of(new VoucherService.LineInput(accrued, "Accrued janitorial services", new BigDecimal("600.00")))))).id();
        assertThatThrownBy(() -> Actors.as(accountant, () -> schedules.settle(a.id(), dv, new BigDecimal("600.00")))).isInstanceOf(Errors.Conflict.class);
        Actors.as(clerk, () -> vouchers.submit(dv, null));
        wf.approve(VoucherService.WORKFLOW, dv, chief);
        assertThatThrownBy(() -> Actors.as(accountant, () -> schedules.settle(a.id(), dv, new BigDecimal("600.01")))).isInstanceOf(Errors.RuleViolation.class);
        var settled = Actors.as(accountant, () -> schedules.settle(a.id(), dv, new BigDecimal("600.00")));
        assertThat(settled.settled()).isEqualByComparingTo("600.00");
        assertThat(settled.balance()).isEqualByComparingTo("0.00");
        assertThatThrownBy(() -> Actors.as(accountant, () -> schedules.settle(a.id(), dv, new BigDecimal("1.00")))).isInstanceOf(Errors.RuleViolation.class);
        // a prepaid schedule is not settled
        assertThatThrownBy(() -> Actors.as(accountant, () -> schedules.settle(p.id(), dv, new BigDecimal("1.00")))).isInstanceOf(Errors.Conflict.class);
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                JOIN org.org_unit u ON u.id = b.org_unit_id WHERE a.code = :c AND u.public_id = :u""").param("c", code).param("u", office)
                .query(BigDecimal.class).single();
    }
}
