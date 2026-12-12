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
import org.junit.jupiter.api.Assumptions;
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
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.suppliers.internal.SupplierFixtures;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.ConfigLookup;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Cash position and funds (TOR 15.1-15.4, 15.6), on a bank account of its own under a department of its own: a check
 * issued and cancelled, the same check voided when the report starts after its date, checks issued, released and on
 * hand, and a stale check, rolled forward from the beginning balance to the ending balance per books; the checks behind
 * each figure; the cash requirement in due buckets; the sources and application of the fund; and the checks per fund.
 * Accounts, amounts and tax codes are synthetic test data.
 */
@Tag("TOR-15.1")
@Tag("TOR-15.2")
@Tag("TOR-15.3")
@Tag("TOR-15.4")
@Tag("TOR-15.6")
class CashPositionIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    CheckService checks;
    @Autowired
    CashBalanceReport balance;
    @Autowired
    CashRequirementReport requirement;
    @Autowired
    FundSourcesApplication sources;
    @Autowired
    CheckFundConsolidation consolidation;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    final LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    @Test
    void theCashBalanceRollsForwardPerBankAccountAndFundWithEveryCheckBehindIt() {
        var fx = new IdentityFixtures(ctx);
        var clerk = user(fx, "AP Clerk", "AP_CLERK");
        var chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        var controller = user(fx, "Controller", "CONTROLLER");
        var preparer = user(fx, "Check Preparer", "CHECK_PREPARER");
        var sig1 = user(fx, "Signatory One", "CHECK_SIGNATORY_1");
        var sig2 = user(fx, "Signatory Two", "CHECK_SIGNATORY_2");
        var disburser = user(fx, "Disbursing Officer", "DISBURSING_OFFICER");
        var treasurer = user(fx, "Treasurer", "TREASURER");
        var treasuryOfficer = user(fx, "Treasury Officer", "TREASURY_OFFICER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var supplierAdmin = user(fx, "Supplier Admin", "SUPPLIER_ADMIN");
        var supplierApprover = user(fx, "Supplier Approver", "SUPPLIER_APPROVER");
        var outsider = user(fx, "Requisitioner", "REQUISITIONER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (CashPositionIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            onceForTheDatabase(fx, acct, chief, controller);
        }
        var start = today.minusDays(10).getYear() == today.getYear() ? today.minusDays(10) : LocalDate.of(today.getYear(), 1, 2);
        Assumptions.assumeTrue(start.plusDays(1).isBefore(today), "needs two days of the year before today");
        var sfx = Long.toString(System.nanoTime() % 1_000_000);
        var org = new OrgFixtures(ctx);
        var head = org.unit(chief, "CPH" + sfx, AccountingFixtures.EPOCH);
        var dept = org.child(chief, "CPD" + sfx, head, AccountingFixtures.EPOCH);
        var otherDept = org.child(chief, "CPE" + sfx, head, AccountingFixtures.EPOCH);
        var expense = acct.account(controller, "5Q" + sfx, "EXPENSE", null, true, false, null);
        var apControl = acct.account(controller, "2Q" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        var bankGl = acct.account(controller, "1Q" + sfx, "ASSET", null, true, false, null);
        var equity = acct.account(controller, "3Q" + sfx, "EQUITY", null, true, false, null);
        var supplier = new SupplierFixtures(ctx).supplier(supplierAdmin, supplierApprover, "SQ" + sfx, "Synthetic Cash Supplies " + sfx,
                "7" + String.format("%08d", Long.parseLong(sfx)) + "00000", PayablesAndChecksIT.TAX_CATEGORY, apControl);
        new CashFixtures(ctx).bankAccount(treasuryOfficer, treasurer, "BQ" + sfx, "Synthetic Bank", "66" + sfx, "OPERATING", dept, bankGl);
        var bank = jdbc.sql("SELECT public_id FROM cash.bank_account WHERE code = :c").param("c", "BQ" + sfx).query(UUID.class).single();
        Actors.as(preparer, () -> checks.registerBooklet(bank, 1, 50, 6));
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,CPD" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "q" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        var funding = new BigDecimal("100000.00");
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest("test", "FUNDING", "FQ" + sfx, "IN", null, start, start, false,
                "Funding", List.of(new PostingApi.Line(bankGl, "OPERATING", dept, funding, null, null, null, null),
                        new PostingApi.Line(equity, "OPERATING", dept, null, funding, null, null, null))))));
        var ap = new ApTestSupport(ctx);
        java.util.function.Function<String, UUID> voucher = gross -> {
            var id = ap.draft(clerk, "OPERATING", dept, supplier, today, "Cash position " + sfx, "SQ-" + sfx + "-" + gross, expense, gross);
            ap.submit(clerk, id, null);
            new WorkflowFixtures(ctx).approve("AP_DV", id, chief);
            return id;
        };
        // A: issued the day after the funding, cancelled today
        var dvA = voucher.apply("1120.00");
        var a = Actors.as(preparer, () -> checks.prepare(dvA, bank, start.plusDays(1)));
        Actors.as(preparer, () -> checks.requestCancel(a.id(), "Wrong payee name (test)", "SPOILED"));
        new WorkflowFixtures(ctx).approve(CheckService.CANCEL_WORKFLOW, a.id(), treasurer);
        // B: issued and released today; C: issued today, on hand
        var dvB = voucher.apply("2240.00");
        var b = Actors.as(preparer, () -> checks.prepare(dvB, bank, today));
        Actors.as(sig1, () -> checks.sign(b.id(), 1));
        Actors.as(sig2, () -> checks.sign(b.id(), 2));
        Actors.as(disburser, () -> checks.release(b.id(), "Supplier representative"));
        var dvC = voucher.apply("3360.00");
        var c = Actors.as(preparer, () -> checks.prepare(dvC, bank, today));
        // D: an old released check, taken back as stale today (when the year allows a 180-day-old check)
        var old = today.minusDays(200);
        var withStale = old.getYear() == today.getYear();
        BigDecimal staleAmount = BigDecimal.ZERO;
        if (withStale) {
            var dvD = voucher.apply("4480.00");
            var d = Actors.as(preparer, () -> checks.prepare(dvD, bank, old));
            Actors.as(sig1, () -> checks.sign(d.id(), 1));
            Actors.as(sig2, () -> checks.sign(d.id(), 2));
            Actors.as(disburser, () -> checks.release(d.id(), "Payee"));
            Actors.as(preparer, () -> checks.requestStale(d.id(), "Not presented within the period (test)"));
            new WorkflowFixtures(ctx).approve(CheckService.STALE_WORKFLOW, d.id(), treasurer);
            staleAmount = d.amount();
        }
        // E: approved, no check yet
        var dvE = voucher.apply("5600.00");

        // --- TOR 15.3 / 15.6: from the funding date, the spoiled check is cancelled (issued and taken back in the period) ---
        var r = Actors.as(preparer, () -> balance.balance(start, today, null, bank, "DEPARTMENT", ReportingDimensions.By.ALL));
        var row = r.accounts().getFirst();
        assertThat(r.accounts()).hasSize(1);
        assertThat(row.fundCode()).isEqualTo("OPERATING");
        assertThat(row.beginning()).isEqualByComparingTo(staleAmount.negate());
        assertThat(row.issued().checks()).isEqualTo(3);
        assertThat(row.issued().amount()).isEqualByComparingTo(a.amount().add(b.amount()).add(c.amount()));
        assertThat(row.cancelled().amount()).isEqualByComparingTo(a.amount());
        assertThat(row.voided().checks()).isZero();
        assertThat(row.stale().amount()).isEqualByComparingTo(staleAmount);
        assertThat(row.otherEntries()).isEqualByComparingTo(funding); // the funding entry is not a deposit or transfer
        assertThat(row.ending()).isEqualByComparingTo(funding.subtract(b.amount()).subtract(c.amount()));
        assertThat(row.unreleased().amount()).isEqualByComparingTo(c.amount());
        assertThat(row.outstanding().amount()).isEqualByComparingTo(b.amount());
        assertThat(row.group()).isNotBlank();
        assertThat(r.groups()).singleElement().satisfies(g -> assertThat(g.ending()).isEqualByComparingTo(row.ending()));
        assertThat(r.funds()).singleElement().satisfies(f -> {
            assertThat(f.key()).isEqualTo("OPERATING");
            assertThat(f.otherEntries()).isEqualByComparingTo(funding);
        });
        // --- from today, the same check was recorded as issued before: it is void ---
        var t = Actors.as(preparer, () -> balance.balance(today, today, "OPERATING", bank, null, ReportingDimensions.By.ALL)).accounts().getFirst();
        assertThat(t.beginning()).isEqualByComparingTo(funding.subtract(a.amount()).subtract(staleAmount));
        assertThat(t.issued().checks()).isEqualTo(2);
        assertThat(t.cancelled().checks()).isZero();
        assertThat(t.voided().amount()).isEqualByComparingTo(a.amount());
        assertThat(t.otherEntries()).isEqualByComparingTo("0");
        assertThat(t.ending()).isEqualByComparingTo(row.ending());
        var voids = Actors.as(preparer, () -> balance.checks("VOID", today, today, null, bank, ReportingDimensions.By.ALL));
        assertThat(voids.checks()).singleElement().satisfies(l -> {
            assertThat(l.checkNo()).isEqualTo(a.checkNo());
            assertThat(l.statusAsOf()).isEqualTo("Spoiled");
            assertThat(l.movedOn()).isEqualTo(today);
        });
        assertThat(Actors.as(preparer, () -> balance.checks("OUTSTANDING", start, today, null, bank, ReportingDimensions.By.ALL)).checks())
                .extracting(CashBalanceReport.CheckLine::checkNo).containsExactly(b.checkNo());
        // as of the day before today, checks C and B did not exist and A was still on hand (so was D, dated back but prepared only today)
        var before = Actors.as(preparer, () -> balance.balance(start, today.minusDays(1), null, bank, null, ReportingDimensions.By.ALL)).accounts().getFirst();
        assertThat(before.unreleased().amount()).isEqualByComparingTo(a.amount().add(staleAmount));
        assertThat(before.ending()).isEqualByComparingTo(funding.subtract(a.amount()).subtract(staleAmount));
        // Report by: the department holding the account covers it, another does not
        var byDept = Actors.as(preparer, () -> balance.balance(start, today, null, null, null, new ReportingDimensions.By(dept, null)));
        assertThat(byDept.accounts()).extracting(CashBalanceReport.AccountRow::bankAccountCode).containsExactly("BQ" + sfx);
        assertThat(byDept.coverage()).isNotBlank();
        assertThat(Actors.as(preparer, () -> balance.balance(start, today, null, null, null, new ReportingDimensions.By(otherDept, null))).accounts())
                .isEmpty();
        assertThatThrownBy(() -> Actors.as(preparer, () -> balance.balance(today, start, null, bank, null, ReportingDimensions.By.ALL)))
                .isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(outsider, () -> balance.balance(start, today, null, bank, null, ReportingDimensions.By.ALL)))
                .isInstanceOf(Errors.Forbidden.class);

        // --- TOR 15.1: the vouchers of the department due for payment ---
        var req = Actors.as(preparer, () -> requirement.requirement("OPERATING", today.plusDays(30), new ReportingDimensions.By(dept, null)));
        var op = req.funds().stream().filter(f -> f.fundCode().equals("OPERATING")).findFirst().orElseThrow();
        var netA = ap.get(clerk, dvA).netAmount();
        var netE = ap.get(clerk, dvE).netAmount();
        assertThat(op.items()).filteredOn(i -> !i.inProcess()).extracting(CashRequirementReport.Item::amount)
                .usingElementComparator(BigDecimal::compareTo).containsExactlyInAnyOrder(netA, netE); // A is payable again after its cancellation
        assertThat(op.items()).filteredOn(CashRequirementReport.Item::inProcess).singleElement()
                .satisfies(i -> assertThat(i.amount()).isEqualByComparingTo(c.amount()));
        assertThat(op.buckets().stream().map(CashRequirementReport.Bucket::amount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(netA.add(netE));
        assertThat(op.items()).allSatisfy(i -> {
            assertThat(i.bucket()).isEqualTo(CashRequirementSettings.bucket(i.daysToDue(), req.buckets()));
            assertThat(i.dueDate()).isEqualTo(today.plusDays(i.daysToDue()));
        });
        assertThat(op.required()).isEqualByComparingTo(netA.add(netE));
        assertThat(op.bankAccounts()).contains("BQ" + sfx);

        // --- increment 130: the rules in force are named on the heading; obligations not yet vouchered, off then on ---
        assertThat(req.settings()).extracting(CashRequirementSettings.InForce::key).containsExactly(CashRequirementSettings.DUE_RULE_KEY,
                CashRequirementSettings.BUCKETS_KEY, CashRequirementSettings.OBLIGATIONS_KEY);
        assertThat(req.obligationsCounted()).isFalse();
        assertThat(op.obligations()).isEmpty();
        // an approved purchase order of the department, 10,000.00 of which is already on a voucher (as procurement leaves it)
        var poId = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO procurement.purchase_order (public_id, po_no, supplier_id, fund_code, org_unit_id, po_date, expected_delivery, status,
                    total_amount, prepared_by, created_at, row_version)
                SELECT :id, :no, s.id, 'OPERATING', u.id, :d, :exp, 'APPROVED', 25000.00, :by, SYSUTCDATETIME(), 0
                FROM sup.supplier s, org.org_unit u WHERE s.public_id = :sup AND u.public_id = :unit""")
                .param("id", poId).param("no", "PO-Q" + sfx).param("d", today).param("exp", today.plusDays(12)).param("by", clerk)
                .param("sup", supplier).param("unit", dept).update();
        jdbc.sql("""
                INSERT INTO ap.supplier_invoice (public_id, supplier_id, po_id, po_no, fund_code, org_unit_id, invoice_no, invoice_date, received_date,
                    stated_total, total_amount, receipt_amount, status, dv_id, prepared_by, created_at, row_version)
                SELECT NEWID(), s.id, :po, :pono, 'OPERATING', dv.org_unit_id, :no, :d, :d, 10000.00, 10000.00, 10000.00, 'VOUCHERED', dv.id, :by,
                    SYSUTCDATETIME(), 0
                FROM sup.supplier s, ap.disbursement_voucher dv WHERE s.public_id = :sup AND dv.public_id = :dv""")
                .param("po", poId).param("pono", "PO-Q" + sfx).param("no", "SI-Q" + sfx).param("d", today).param("by", clerk).param("sup", supplier).param("dv", dvE).update();
        var off = Actors.as(preparer, () -> requirement.requirement("OPERATING", today.plusDays(30), new ReportingDimensions.By(dept, null)));
        assertThat(off.funds().getFirst().obligations()).isEmpty(); // switched off: approved vouchers only
        assertThat(off.funds().getFirst().required()).isEqualByComparingTo(netA.add(netE));
        var cfgMaker = user(fx, "Config Maker 130", "CONFIG_MAKER");
        var cfgChecker = user(fx, "Config Approver 130", "CONFIG_APPROVER");
        var cfg = new ConfigTestSupport(ctx);
        cfg.approved(cfgMaker, cfgChecker, CashRequirementSettings.OBLIGATIONS_KEY, "true", today);
        cfg.approved(cfgMaker, cfgChecker, CashRequirementSettings.DUE_RULE_KEY, "{\"basis\":\"VOUCHER_DATE_PLUS_FIXED_DAYS\",\"fixedDays\":5}", today);
        cfg.approved(cfgMaker, cfgChecker, CashRequirementSettings.BUCKETS_KEY, """
                [{"code":"PAST","label":"Overdue","to":-1},{"code":"WEEK","label":"Due within 7 days","from":0,"to":7},\
                {"code":"LATER","label":"Due after 7 days","from":8}]""", today);
        var on = Actors.as(preparer, () -> requirement.requirement("OPERATING", today.plusDays(30), new ReportingDimensions.By(dept, null)));
        assertThat(on.obligationsCounted()).isTrue();
        assertThat(on.settings()).allSatisfy(x -> {
            assertThat(x.placeholder()).isFalse();
            assertThat(x.effectiveFrom()).isEqualTo(today);
        });
        var opOn = on.funds().getFirst();
        assertThat(opOn.obligations()).singleElement().satisfies(o -> {
            assertThat(o.poNo()).isEqualTo("PO-Q" + sfx);
            assertThat(o.vouchered()).isEqualByComparingTo("10000.00");
            assertThat(o.amount()).isEqualByComparingTo("15000.00");
            assertThat(o.dueDate()).isEqualTo(today.plusDays(17)); // expected delivery plus the fixed 5 days
            assertThat(o.bucket()).isEqualTo("LATER");
        });
        assertThat(opOn.buckets()).extracting(CashRequirementReport.Bucket::code).containsExactly("PAST", "WEEK", "LATER");
        assertThat(opOn.items()).filteredOn(i -> !i.inProcess()).allSatisfy(i -> {
            assertThat(i.dueDate()).isEqualTo(today.plusDays(5)); // the vouchers are dated today: today plus the fixed 5 days
            assertThat(i.bucket()).isEqualTo("WEEK");
        });
        assertThat(opOn.obligationsTotal()).isEqualByComparingTo("15000.00");
        assertThat(opOn.required()).isEqualByComparingTo(netA.add(netE).add(new BigDecimal("15000.00")));
        assertThat(opOn.buckets().getLast().obligationAmount()).isEqualByComparingTo("15000.00");
        assertThat(opOn.buckets().getLast().cumulative()).isEqualByComparingTo(opOn.required());
        // back off from tomorrow: today's report still counts them (effective-dated)
        cfg.approved(cfgMaker, cfgChecker, CashRequirementSettings.OBLIGATIONS_KEY, "false", today.plusDays(1));
        assertThat(Actors.as(preparer, () -> requirement.requirement("OPERATING", today.plusDays(30), new ReportingDimensions.By(dept, null)))
                .obligationsCounted()).isTrue();

        // --- TOR 15.2: sources and application of the Operating Fund for the department ---
        var st = Actors.as(preparer, () -> sources.statement(start, today, "OPERATING", new ReportingDimensions.By(dept, null))).funds().getFirst();
        assertThat(st.beginning()).isEqualByComparingTo(staleAmount.negate());
        assertThat(st.ending()).isEqualByComparingTo(row.ending());
        assertThat(st.sources()).filteredOn(l -> l.accountCode().equals(equity)).singleElement()
                .satisfies(l -> assertThat(l.amount()).isEqualByComparingTo(funding));
        assertThat(st.applications()).filteredOn(l -> l.accountCode().equals(apControl)).singleElement()
                .satisfies(l -> assertThat(l.amount()).isEqualByComparingTo(b.amount().add(c.amount())));
        assertThat(st.unexplained()).isEqualByComparingTo("0");

        // --- TOR 15.4: issued and released checks of the fund, with every check ---
        // check D, dated back, was released today: it counts as released in the period
        var releasedCount = withStale ? 2 : 1;
        var releasedAmount = b.amount().add(staleAmount);
        var con = Actors.as(preparer, () -> consolidation.consolidate(start, today, "OPERATING", new ReportingDimensions.By(dept, null)));
        assertThat(con.funds()).singleElement().satisfies(f -> {
            assertThat(f.fundCode()).isEqualTo("OPERATING");
            assertThat(f.sums().issued()).isEqualTo(3);
            assertThat(f.sums().takenBack()).isEqualTo(1);
            assertThat(f.sums().issuedNet()).isEqualByComparingTo(b.amount().add(c.amount()));
            assertThat(f.sums().released()).isEqualTo(releasedCount);
            assertThat(f.sums().releasedAmount()).isEqualByComparingTo(releasedAmount);
            assertThat(f.bankAccounts()).singleElement().satisfies(g -> assertThat(g.checks()).hasSize(2 + releasedCount));
        });
    }

    /** Global settings shared with the other check tests (keyed globally, set once whichever test runs first). */
    private void onceForTheDatabase(IdentityFixtures fx, AccountingFixtures acct, long chief, long controller) {
        var lookup = ctx.getBean(ConfigLookup.class);
        if (lookup.effective("ap.withholding-taxes", AccountingFixtures.EPOCH).isPresent()) {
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
        acct.rule(chief, controller, "CHECK", "STALE", null, null,
                acct.account(controller, PayablesAndChecksIT.STALE_ACCOUNT, "LIABILITY", null, true, false, null));
    }
}
