package ph.gov.pcso.fas.checkmanagement.internal;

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
import org.springframework.transaction.support.TransactionTemplate;
import ph.gov.pcso.fas.accounting.PostingApi;
import ph.gov.pcso.fas.accounting.internal.AccountingFixtures;
import ph.gov.pcso.fas.accountspayable.internal.ApTestSupport;
import ph.gov.pcso.fas.cashmanagement.internal.CashFixtures;
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.imports.internal.ImportTestSupport;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 92: the check's life cycle, tags and journals (TOR 15.5, 15.7, 15.8, 15.10, 15.12, 15.17). Accounts, amounts
 * and names are synthetic test data.
 */
@Tag("TOR-15.5")
@Tag("TOR-15.7")
@Tag("TOR-15.8")
@Tag("TOR-15.10")
@Tag("TOR-15.12")
@Tag("TOR-15.17")
class CheckLifeCycleIT extends SqlServerIntegrationTest {

    static final String STALE_ACCOUNT = PayablesAndChecksIT.STALE_ACCOUNT;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CheckService checks;
    @Autowired
    CheckTagging tagging;
    @Autowired
    CheckLifeCycleReports reports;
    @Autowired
    CheckJournalVouchers jevs;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long clerk, chief, controller, preparer, sig1, sig2, disburser, treasurer, accountant;
    String sfx, expense, apControl, bankGl, equity;
    UUID unit, supplier, bank;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    ApTestSupport ap;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        preparer = user(fx, "Check Preparer", "CHECK_PREPARER");
        sig1 = user(fx, "Signatory One", "CHECK_SIGNATORY_1");
        sig2 = user(fx, "Signatory Two", "CHECK_SIGNATORY_2");
        disburser = user(fx, "Disbursing Officer", "DISBURSING_OFFICER");
        treasurer = user(fx, "Treasurer", "TREASURER");
        accountant = user(fx, "Accountant", "ACCOUNTANT");
        var treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        var year = today.getYear();
        synchronized (PayablesAndChecksIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", year).query(Long.class).single() == 0) {
                acct.year(chief, year);
                acct.openYear(chief, year);
            }
            once(fx, acct);
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "LC" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5L" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2L" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        bankGl = acct.account(controller, "1L" + sfx, "ASSET", null, true, false, null);
        equity = acct.account(controller, "3L" + sfx, "EQUITY", null, true, false, null);
        supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SL" + sfx, "Lifecycle Supplies " + sfx,
                "7" + String.format("%08d", Long.parseLong(sfx)) + "00000", PayablesAndChecksIT.TAX_CATEGORY, apControl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BL" + sfx, "Synthetic Bank", "66" + sfx, "OPERATING", unit, bankGl);
        bank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", "BL" + sfx).query(UUID.class).single();
        Actors.as(preparer, () -> checks.registerBooklet(bank, 1, 50, 6));
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + year + ",OPERATING,LC" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "l" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        ap = new ApTestSupport(ctx);
        var a = new BigDecimal("50000.00");
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "LF" + sfx, "IN", null, today, today, false,
                "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", unit, a, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", unit, null, a, null, null, null))))));
    }

    /** The same global settings as PayablesAndChecksIT, whichever class runs first. */
    private void once(IdentityFixtures fx, AccountingFixtures acct) {
        if (ctx.getBean(ConfigLookup.class).effective("ap.withholding-taxes", AccountingFixtures.EPOCH).isPresent()) {
            return;
        }
        var maker = user(fx, "Config Maker", "CONFIG_MAKER");
        var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        var cfg = new ConfigTestSupport(ctx);
        cfg.approved(maker, checker, "ap.withholding-taxes", """
                [{"code":"ITW1","name":"Synthetic 1%","rate":0.01,"base":"NET_OF_VAT","vatRate":0.12,"rounding":"HALF_UP","categories":["ITGOODS"]}]""",
                AccountingFixtures.EPOCH);
        cfg.approved(maker, checker, "checks.stale-after-days", "180", AccountingFixtures.EPOCH);
        if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'DISBURSEMENT_VOUCHER'").query(Long.class).single() == 0) {
            cfg.series(maker, checker, "DISBURSEMENT_VOUCHER", "Disbursement vouchers", "DISBURSEMENT_VOUCHER", List.of("FUND"),
                    "DV-{FUND}-{YYYY}-{SEQ:5}", AccountingFixtures.EPOCH);
        }
        acct.rule(chief, controller, "AP_VOUCHER", "WITHHOLDING", null, "ITW1",
                acct.account(controller, PayablesAndChecksIT.WHT_ACCOUNT, "LIABILITY", null, true, false, null));
        acct.rule(chief, controller, "CHECK", "STALE", null, null, acct.account(controller, STALE_ACCOUNT, "LIABILITY", null, true, false, null));
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    private UUID approvedVoucher(String gross) {
        var id = ap.draft(clerk, "OPERATING", unit, supplier, today, "Lifecycle supplies " + sfx, "LS-" + sfx + gross, expense, gross);
        ap.submit(clerk, id, null);
        new WorkflowFixtures(ctx).approve("AP_DV", id, chief);
        return id;
    }

    private CheckService.CheckView signed(String gross, LocalDate date) {
        var c = Actors.as(preparer, () -> checks.prepare(approvedVoucher(gross), bank, date));
        Actors.as(sig1, () -> checks.sign(c.id(), 1));
        return Actors.as(sig2, () -> checks.sign(c.id(), 2));
    }

    private CheckTagging.ReleaseInput release(String to) {
        return new CheckTagging.ReleaseInput(to, "UMID", "0111-2222333-4", null, null, null);
    }

    private BigDecimal gl(String code) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(b.debit_total - b.credit_total), 0) FROM acct.gl_balance b JOIN acct.account a ON a.id = b.account_id
                WHERE a.code = :c""").param("c", code).query(BigDecimal.class).single();
    }

    private String status(UUID check) {
        return jdbc.sql("SELECT status FROM chk.[check] WHERE public_id = :id").param("id", check).query(String.class).single();
    }

    /** TOR 15.8: tagging stale generates the JEV at once; nothing posts until approval; a refusal posts nothing; the approval posts exactly it. */
    @Test
    void staleTaggingGeneratesAJevHeldForApprovalBeforePosting() {
        var old = today.minusDays(200);
        if (old.getYear() != today.getYear()) {
            return; // early in the year a check cannot be dated 200 days back inside the open year
        }
        var c = signed("2240.00", old);
        Actors.as(disburser, () -> tagging.release(c.id(), release("Payee")));
        var bankBefore = gl(bankGl);
        // the stale list as of today has it, not yet tagged; as of a day before its stale date it is not there
        var list = Actors.as(preparer, () -> reports.stale(today, bank, null));
        assertThat(list.checks()).singleElement().satisfies(r -> {
            assertThat(r.tagging()).isEqualTo("Not yet tagged");
            assertThat(r.canTag()).isTrue();
            assertThat(r.staleSince()).isEqualTo(old.plusDays(180));
        });
        assertThat(Actors.as(preparer, () -> reports.stale(old.plusDays(179), bank, null)).checks()).isEmpty();

        Actors.as(preparer, () -> checks.requestStale(c.id(), "Not encashed within six months"));
        var held = Actors.as(preparer, () -> jevs.ofCheck(c.id()));
        assertThat(held).singleElement().satisfies(j -> {
            assertThat(j.status()).isEqualTo("PENDING");
            assertThat(j.event()).isEqualTo("STALE");
            assertThat(j.total()).isEqualByComparingTo("2220");
            assertThat(j.lines()).extracting(CheckJournalVouchers.JevLine::accountCode).containsExactly(bankGl, STALE_ACCOUNT);
            assertThat(j.lines().get(0).debit()).isEqualByComparingTo("2220");
            assertThat(j.lines().get(1).credit()).isEqualByComparingTo("2220");
        });
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore); // nothing posted yet
        new WorkflowFixtures(ctx).reject(CheckService.STALE_WORKFLOW, c.id(), treasurer, "Payee will encash this week");
        assertThat(status(c.id())).isEqualTo("RELEASED");
        assertThat(Actors.as(preparer, () -> jevs.ofCheck(c.id()))).singleElement().satisfies(j -> {
            assertThat(j.status()).isEqualTo("REJECTED");
            assertThat(j.journalId()).isNull();
        });
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore);

        // tagged again from the stale list (several at once; one check not stale is reported, not tagged)
        var fresh = signed("1120.00", today);
        Actors.as(disburser, () -> tagging.release(fresh.id(), release("Payee")));
        var results = Actors.as(preparer, () -> tagging.tagStale(List.of(c.id(), fresh.id()), "Still not encashed"));
        assertThat(results).extracting(CheckTagging.TagResult::tagged).containsExactly(true, false);
        assertThat(Actors.as(preparer, () -> reports.stale(today, bank, null)).checks()).singleElement()
                .satisfies(r -> assertThat(r.tagging()).isEqualTo("Tagged stale, awaiting approval"));
        var beforeApproval = gl(bankGl);
        new WorkflowFixtures(ctx).approve(CheckService.STALE_WORKFLOW, c.id(), treasurer);
        assertThat(status(c.id())).isEqualTo("STALE");
        assertThat(gl(bankGl).subtract(beforeApproval)).isEqualByComparingTo("2220");
        var posted = Actors.as(preparer, () -> jevs.ofCheck(c.id())).getFirst();
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(posted.journalNo()).isNotBlank();
        assertThat(jdbc.sql("SELECT decided_by FROM chk.check_jev WHERE public_id = :id").param("id", posted.id()).query(Long.class).single()).isEqualTo(treasurer);
        assertThat(jdbc.sql("SELECT stale_journal_id FROM chk.[check] WHERE public_id = :id").param("id", c.id()).query(UUID.class).single())
                .isEqualTo(posted.journalId());
        assertThat(Actors.as(preparer, () -> reports.stale(today, bank, null)).checks()).singleElement().satisfies(r -> {
            assertThat(r.tagging()).isEqualTo("Tagged stale, approved");
            assertThat(r.journalNo()).isEqualTo(posted.journalNo());
        });
    }

    /** TOR 15.10: void and cancel generate the reversing JEV on tagging and post it on approval; a blank form is voided with nothing posted. */
    @Test
    void voidAndCancelGenerateTheirJournalsAndSpoiledFormsPostNothing() {
        var bankBefore = gl(bankGl);
        var c = Actors.as(preparer, () -> checks.prepare(approvedVoucher("3360.00"), bank, today));
        assertThat(gl(bankGl).subtract(bankBefore)).isEqualByComparingTo("-3330");
        Actors.as(preparer, () -> checks.requestCancel(c.id(), "Payee name misspelled", "VOID"));
        var held = Actors.as(preparer, () -> jevs.ofCheck(c.id())).getFirst();
        assertThat(held.event()).isEqualTo("VOID");
        assertThat(held.status()).isEqualTo("PENDING");
        assertThat(held.lines()).anySatisfy(l -> {
            assertThat(l.accountCode()).isEqualTo(bankGl);
            assertThat(l.debit()).isEqualByComparingTo("3330");
        });
        assertThat(held.lines()).anySatisfy(l -> {
            assertThat(l.accountCode()).isEqualTo(apControl);
            assertThat(l.credit()).isEqualByComparingTo("3330");
            assertThat(l.subledgerRef()).isEqualTo("SL" + sfx);
        });
        assertThat(gl(bankGl).subtract(bankBefore)).isEqualByComparingTo("-3330"); // held
        new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, c.id(), treasurer);
        assertThat(gl(bankGl)).isEqualByComparingTo(bankBefore);
        assertThat(jdbc.sql("SELECT cancel_kind FROM chk.[check] WHERE public_id = :id").param("id", c.id()).query(String.class).single()).isEqualTo("SPOILED");
        var posted = Actors.as(preparer, () -> jevs.ofCheck(c.id())).getFirst();
        assertThat(posted.status()).isEqualTo("POSTED");
        assertThat(jdbc.sql("SELECT cancel_journal_id FROM chk.[check] WHERE public_id = :id").param("id", c.id()).query(UUID.class).single())
                .isEqualTo(posted.journalId());
        assertThat(Actors.as(preparer, () -> reports.timeline(c.id())).tags()).contains("Void");

        // a spoiled blank form: the next number is voided, nothing posted; the next check takes the number after it
        var before = gl(bankGl);
        var form = Actors.as(preparer, () -> tagging.voidForm(bank, "Torn in the printer before use"));
        assertThat(form.checkNo()).isEqualTo("000002");
        assertThat(form.status()).isEqualTo("PENDING");
        assertThat(gl(bankGl)).isEqualByComparingTo(before);
        var next = Actors.as(preparer, () -> checks.prepare(approvedVoucher("1120.00"), bank, today));
        assertThat(next.checkNo()).isEqualTo("000003");
        new WorkflowFixtures(ctx).approve(CheckTagging.FORM_VOID_WORKFLOW, form.id(), treasurer);
        assertThat(Actors.as(preparer, () -> tagging.formVoids(bank))).singleElement().satisfies(f -> {
            assertThat(f.status()).isEqualTo("APPROVED");
            assertThat(f.decidedBy()).isNotBlank();
        });
    }

    /** TOR 15.17: available automatically once fully signed with the principal signature, never without it. */
    @Test
    void availableOnlyOnThePrincipalSignature() {
        var wf = new WorkflowFixtures(ctx);
        CheckService.CheckView noPrincipal;
        wf.route(ctx, CheckService.SIGN_WORKFLOW, new Object[] {"Countersignature", "chk:check:sign1", null});
        try {
            noPrincipal = Actors.as(preparer, () -> checks.prepare(approvedVoucher("1680.00"), bank, today));
        } finally {
            wf.route(ctx, CheckService.SIGN_WORKFLOW, new Object[] {"Countersignature", "chk:check:sign1", null},
                    new Object[] {"Principal signature", "chk:check:sign2", null});
        }
        Actors.as(sig1, () -> checks.sign(noPrincipal.id(), 1));
        assertThat(status(noPrincipal.id())).isEqualTo("PARTLY_SIGNED"); // the routing ended without the principal
        assertThatThrownBy(() -> Actors.as(disburser, () -> tagging.release(noPrincipal.id(), release("Payee")))).isInstanceOf(Errors.Conflict.class);

        var c = Actors.as(preparer, () -> checks.prepare(approvedVoucher("2800.00"), bank, today));
        assertThat(Actors.as(sig1, () -> checks.sign(c.id(), 1)).status()).isEqualTo("PARTLY_SIGNED");
        assertThat(Actors.as(sig2, () -> checks.sign(c.id(), 2)).status()).isEqualTo("AVAILABLE");
        assertThat(jdbc.sql("""
                SELECT changed_by FROM chk.check_status_history h JOIN chk.[check] c ON c.id = h.check_id
                WHERE c.public_id = :id AND h.to_status = 'AVAILABLE'""").param("id", c.id()).query(Long.class).single()).isEqualTo(sig2);
    }

    /** TOR 15.12, 15.5, 15.7: on hand, release with ID, paid tag, reported as disbursed and received by accounting, and the monitor. */
    @Test
    void tagsFollowTheCheckFromPreparationToReleaseAndReport() {
        var c = signed("4480.00", today);
        Actors.as(disburser, () -> tagging.onHand(List.of(c.id()), "Disbursing Officer", "Cashier's vault", null));
        var monitor = Actors.as(preparer, () -> reports.monitor(today, bank, null, false));
        assertThat(monitor.checks()).filteredOn(r -> r.checkId().equals(c.id())).singleElement().satisfies(r -> {
            assertThat(r.stageCode()).isEqualTo("AVAILABLE");
            assertThat(r.onHand()).isTrue();
            assertThat(r.reported()).isFalse();
        });
        // the monitor as of yesterday: the check did not exist yet
        assertThat(Actors.as(preparer, () -> reports.monitor(today.minusDays(1), bank, null, true)).checks()).isEmpty();

        Actors.as(disburser, () -> tagging.release(c.id(), new CheckTagging.ReleaseInput("Juan Dela Cruz (representative)", "Passport", "P1234567A",
                "SPA dated last week", "OR-555", today)));
        // TOR 15.5: the voucher is tagged paid by the disbursing officer, with its billing
        var paid = Actors.as(preparer, () -> reports.paid(today, today, null, "PAID"));
        assertThat(paid.vouchers()).filteredOn(v -> v.payee().contains(sfx)).singleElement().satisfies(v -> {
            assertThat(v.paid()).isTrue();
            assertThat(v.method()).isEqualTo("Check");
            assertThat(v.reference()).isEqualTo("BL" + sfx + ":" + c.checkNo());
            assertThat(v.taggedBy()).isNotBlank();
            assertThat(v.payeeOrNo()).isEqualTo("OR-555");
            assertThat(v.billings()).hasSize(1);
        });
        assertThat(jdbc.sql("SELECT tagged_by FROM chk.paid_tag p JOIN chk.[check] c ON c.id = p.check_id WHERE c.public_id = :id").param("id", c.id())
                .query(Long.class).single()).isEqualTo(disburser);
        assertThatThrownBy(() -> Actors.as(disburser, () -> tagging.onHand(List.of(c.id()), "X", null, null))).isInstanceOf(Errors.Conflict.class);

        var report = Actors.as(disburser, () -> tagging.report(bank, today, today));
        assertThat(report.checks()).extracting(CheckTagging.ReportCheck::checkNo).containsExactly(c.checkNo());
        assertThat(report.status()).isEqualTo("SUBMITTED");
        assertThatThrownBy(() -> Actors.as(disburser, () -> tagging.report(bank, today, today))).isInstanceOf(Errors.RuleViolation.class);
        assertThat(Actors.as(preparer, () -> reports.timeline(c.id())).tags()).contains("Released", "Reported as disbursed");
        var received = Actors.as(accountant, () -> tagging.receive(report.id(), "Checked against the RCI"));
        assertThat(received.status()).isEqualTo("RECEIVED");
        assertThat(received.decidedBy()).isNotBlank();
        var timeline = Actors.as(preparer, () -> reports.timeline(c.id()));
        assertThat(timeline.events()).extracting(CheckLifeCycleReports.Event::what)
                .contains("Prepared", "Signed", "Available for release", "Tagged on hand", "Released", "Receiver's identification recorded",
                        "Payee's official receipt recorded", "Reported as disbursed", "Report received by accounting");
        assertThat(timeline.stages()).extracting(CheckLifeCycleReports.Stage::name).contains("Preparation to release (total)");
        var after = Actors.as(preparer, () -> reports.monitor(today, bank, null, false));
        assertThat(after.checks()).filteredOn(r -> r.checkId().equals(c.id())).singleElement().satisfies(r -> {
            assertThat(r.stageCode()).isEqualTo("RELEASED");
            assertThat(r.reported()).isTrue();
        });
    }

    /** The preparer of a report of checks disbursed cannot receive it; returning it frees its checks. */
    @Test
    void aReportIsReceivedByAnotherPersonOrReturned() {
        var c = signed("5600.00", today);
        Actors.as(disburser, () -> tagging.release(c.id(), release("Payee")));
        var both = user(new IdentityFixtures(ctx), "Officer and Accountant", "DISBURSING_OFFICER");
        new IdentityFixtures(ctx).activeGrant(both, "ACCOUNTANT");
        var report = Actors.as(both, () -> tagging.report(bank, today, today));
        assertThatThrownBy(() -> Actors.as(both, () -> tagging.receive(report.id(), null))).isInstanceOf(Errors.SodViolation.class);
        assertThatThrownBy(() -> Actors.as(disburser, () -> tagging.receive(report.id(), null))).isInstanceOf(Errors.Forbidden.class);
        Actors.as(accountant, () -> tagging.returnReport(report.id(), "Missing the check register page"));
        assertThat(Actors.as(disburser, () -> tagging.report(bank, today, today)).checks()).hasSize(1);
    }
}
