package ph.gov.pcso.fas.accountspayable.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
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
import ph.gov.pcso.fas.accounting.PostingApi;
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
 * A/P entries to the general ledger (TOR 14.1-14.3) on SQL Server: the AP ledger by day, the daily posting proof (agrees,
 * does not agree, a voucher without a journal, review by another accountant), the summary of GL postings against the
 * journals, and supplier confirmation letters from batch to e-mail, online reply and register. The proof and summary
 * days are in 2007, used by no other test.
 */
@Tag("TOR-14.1")
@Tag("TOR-14.2")
@Tag("TOR-14.3")
class ApGlPostingsIT extends SqlServerIntegrationTest {

    static final int YEAR = 2007;

    @Autowired
    ApplicationContext ctx;
    @Autowired
    ApLedgerReports reports;
    @Autowired
    DailyPostingProof proof;
    @Autowired
    SupplierConfirmations confirmations;
    @Autowired
    ApLedgerDocuments documents;
    @Autowired
    VoucherService vouchers;
    @Autowired
    PostingApi posting;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    JdbcClient jdbc;

    long clerk, accountant, chief, controller;
    String sfx, expense, apControl, clearing, supplierCode;
    UUID office, supplier;
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Manila"));
    WorkflowFixtures wf;

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        clerk = user(fx, "AP Clerk", "AP_CLERK");
        accountant = user(fx, "Accountant", "ACCOUNTANT");
        chief = user(fx, "Chief Accountant", "CHIEF_ACCOUNTANT");
        controller = user(fx, "Controller", "CONTROLLER");
        var budgetOfficer = user(fx, "Budget Officer", "BUDGET_OFFICER");
        var budgetApprover = user(fx, "Budget Approver", "BUDGET_APPROVER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (ApGlPostingsIT.class) {
            for (var y : List.of(today.getYear(), YEAR)) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", y).query(Long.class).single() == 0) {
                    acct.year(chief, y);
                    acct.openYear(chief, y);
                }
            }
            var cfg = new ConfigTestSupport(ctx);
            var maker = user(fx, "Config Maker", "CONFIG_MAKER");
            var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'DISBURSEMENT_VOUCHER'").query(Long.class).single() == 0) {
                cfg.series(maker, checker, "DISBURSEMENT_VOUCHER", "DISBURSEMENT_VOUCHER", "DISBURSEMENT_VOUCHER", List.of("FUND"), "DV-{FUND}-{YYYY}-{SEQ:5}",
                        AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'AP_CONFIRMATION'").query(Long.class).single() == 0) {
                cfg.series(maker, checker, "AP_CONFIRMATION", "Supplier confirmation letters", "SUPPLIER_CONFIRMATION", List.of(), "CL-{YYYY}-{SEQ:5}",
                        AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM doc.template_version WHERE document_type = 'SUPPLIER_CONFIRMATION' AND status = 'APPROVED'")
                    .query(Long.class).single() == 0) {
                try {
                    new ph.gov.pcso.fas.documents.internal.DocumentFixtures(ctx).approved(maker, checker, "SUPPLIER_CONFIRMATION",
                            "Supplier confirmation (test)", java.nio.file.Files.readString(
                                    ph.gov.pcso.fas.documents.internal.DocumentFixtures.SAMPLES.resolve("SUPPLIER_CONFIRMATION.html")), "test");
                } catch (java.io.IOException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        office = new OrgFixtures(ctx).unit(chief, "GP" + sfx, AccountingFixtures.EPOCH);
        expense = acct.account(controller, "5G" + sfx, "EXPENSE", null, true, false, null);
        apControl = acct.account(controller, "2G" + sfx, "LIABILITY", null, true, true, "SUPPLIER");
        // a non-control AP clearing account, a payables account by its own posting rule (a subtype no document asks for)
        clearing = acct.account(controller, "2H" + sfx, "LIABILITY", null, true, false, null);
        acct.rule(chief, controller, "AP_MATCH", "CLEARING", null, "T" + sfx, clearing);
        var csv = "year,fund_code,org_unit_code,account_code,amount\n" + today.getYear() + ",OPERATING,GP" + sfx + "," + expense + ",100000.00\n";
        var job = Actors.as(budgetOfficer, () -> ImportTestSupport.upload(ctx, "BUDGET_LINES", "gp" + sfx + ".csv",
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8))));
        Actors.as(budgetOfficer, () -> ImportTestSupport.submit(ctx, job.id()));
        new WorkflowFixtures(ctx).approve("IMPORT_BUDGET_LINES", job.id(), budgetApprover);
        supplierCode = "GS" + sfx;
        supplier = new SupplierFixtures(ctx).supplier(user(fx, "Supplier Admin", "SUPPLIER_ADMIN"), user(fx, "Supplier Approver", "SUPPLIER_APPROVER"),
                supplierCode, "Ledger Supplier " + sfx, "6" + String.format("%08d", Long.parseLong(sfx)) + "00000", null, apControl);
        wf = new WorkflowFixtures(ctx);
    }

    private static long user(IdentityFixtures fx, String name, String role) {
        var id = fx.user(name);
        fx.activeGrant(id, role);
        return id;
    }

    /** A journal of the payables module: Dr expense, Cr the control account for the supplier and, when given, Cr the clearing account naming no one. */
    private void post(LocalDate date, String tagged, String untagged) {
        var lines = new java.util.ArrayList<PostingApi.Line>();
        var total = new BigDecimal(tagged).add(untagged == null ? BigDecimal.ZERO : new BigDecimal(untagged));
        lines.add(new PostingApi.Line(expense, "OPERATING", office, total, null, "Expense (synthetic)", null, null));
        lines.add(new PostingApi.Line(apControl, "OPERATING", office, null, new BigDecimal(tagged), "Payable (synthetic)", "SUPPLIER", supplierCode));
        if (untagged != null) {
            lines.add(new PostingApi.Line(clearing, "OPERATING", office, null, new BigDecimal(untagged), "Clearing naming no supplier (synthetic)", null, null));
        }
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest(VoucherService.MODULE, null, null, null, null, date, date, false,
                "AP test journal " + sfx, lines))));
    }

    private UUID approvedVoucher(String amount) {
        var dv = Actors.as(clerk, () -> vouchers.create(new VoucherService.VoucherInput("OPERATING", office, supplier, today, "Supplies (synthetic " + sfx + ")",
                List.of(new VoucherService.BillingInput("SI-" + sfx + "-" + amount, today, new BigDecimal(amount), null)),
                List.of(new VoucherService.LineInput(expense, null, new BigDecimal(amount)))))).id();
        Actors.as(clerk, () -> vouchers.submit(dv, null));
        wf.approve(VoucherService.WORKFLOW, dv, chief);
        return dv;
    }

    @Test
    void theDailyProofShowsWhetherTheApLedgerAgreesWithTheGeneralLedgerAndIsReviewedByAnotherAccountant() {
        var agreeing = LocalDate.of(YEAR, 3, 10);
        var differing = LocalDate.of(YEAR, 3, 11);
        // a correction moving an amount within the supplier's account: posted, tagged, and the payables records still agree with the control
        reclass(agreeing, "1000.00");
        post(differing, "500.00", "200.00");

        // TOR 14.1: the AP ledger by day, with the untagged line flagged
        var ledger = Actors.as(clerk, () -> reports.ledger(agreeing, differing, "OPERATING", null, null));
        var mine = ledger.lines().stream().filter(l -> l.accountCode().equals(apControl) || l.accountCode().equals(clearing)).toList();
        assertThat(mine).hasSize(4);
        assertThat(mine).filteredOn(l -> !l.tagged()).singleElement().satisfies(l -> {
            assertThat(l.accountCode()).isEqualTo(clearing);
            assertThat(l.credit()).isEqualByComparingTo("200.00");
        });
        assertThat(mine).filteredOn(ApLedgerReports.LedgerLine::tagged).allSatisfy(l -> assertThat(l.supplierName()).isEqualTo("Ledger Supplier " + sfx));
        assertThat(ledger.days()).filteredOn(d -> d.date().equals(differing)).singleElement().satisfies(d -> {
            assertThat(d.untaggedLines()).isEqualTo(1);
            assertThat(d.difference()).isEqualByComparingTo("200.00");
            assertThat(d.agrees()).isFalse();
        });
        assertThat(Actors.as(clerk, () -> reports.ledgerCsv(ledger))).contains(apControl).contains("NO - flagged");
        // TOR 14.1: the payables records (no open voucher or invoice) against each control account at the end of the range
        assertThat(ledger.controls()).filteredOn(c -> c.accountCode().equals(apControl)).singleElement().satisfies(c -> {
            assertThat(c.subsidiary()).isEqualByComparingTo("0.00");
            assertThat(c.control()).isEqualByComparingTo("500.00");
            assertThat(c.difference()).isEqualByComparingTo("500.00");
        });
        assertThat(ledger.controlsAgree()).isFalse();
        assertThat(ledger.agrees()).isFalse();
        assertThatThrownBy(() -> Actors.as(clerk, () -> reports.ledger(differing, agreeing, null, null, null))).isInstanceOf(Errors.RuleViolation.class);

        // the nightly job's proof of each day
        Actors.as(chief, () -> {
            proof.runAsSystem(agreeing);
            proof.runAsSystem(differing);
            return null;
        });
        var a = Actors.as(clerk, () -> proof.get(agreeing));
        assertThat(a.agrees()).isTrue();
        assertThat(a.apLedger()).isEqualByComparingTo("0.00");
        assertThat(a.glDebit()).isEqualByComparingTo("1000.00");
        assertThat(a.runBy()).isEqualTo("Nightly job");
        assertThat(a.reviewRequired()).isTrue();
        assertThat(a.controls()).noneMatch(c -> c.difference().signum() != 0);
        var d = Actors.as(clerk, () -> proof.get(differing));
        assertThat(d.agrees()).isFalse();
        assertThat(d.difference()).isEqualByComparingTo("200.00");
        assertThat(d.items()).extracting(DailyPostingProof.Item::kind).containsExactlyInAnyOrder("UNTAGGED_LINE", "CONTROL_DIFFERENCE", "CONTROL_DIFFERENCE");
        assertThat(d.items()).filteredOn(i -> i.kind().equals("CONTROL_DIFFERENCE") && apControl.equals(i.accountCode())).singleElement()
                .satisfies(i -> assertThat(i.amount()).isEqualByComparingTo("500.00"));
        assertThat(d.controls()).filteredOn(c -> c.accountCode().equals(clearing)).singleElement()
                .satisfies(c -> assertThat(c.control()).isEqualByComparingTo("200.00"));

        // the review: an accountant (the clerk may not), on the figures shown, a note when the day does not agree, and only once
        assertThatThrownBy(() -> Actors.as(clerk, () -> proof.review(agreeing, null, a.rowVersion()))).isInstanceOf(Errors.Forbidden.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> proof.review(agreeing, null, null))).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> proof.review(agreeing, null, a.rowVersion() + 1))).isInstanceOf(Errors.Conflict.class);
        assertThat(Actors.as(accountant, () -> proof.review(agreeing, null, a.rowVersion())).reviewedBy()).isNotNull();
        var reviewed = Actors.as(clerk, () -> proof.get(agreeing)).rowVersion();
        assertThatThrownBy(() -> Actors.as(chief, () -> proof.review(agreeing, null, reviewed))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(accountant, () -> proof.review(differing, " ", d.rowVersion()))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("does not agree");
        assertThat(Actors.as(accountant, () -> proof.review(differing, "Manual entry to AP clearing; supplier to be named by a correcting JEV",
                d.rowVersion())).status()).isEqualTo("REVIEWED_WITH_DIFFERENCE");
        // run again with the same figures by the nightly job: the review stands
        Actors.as(chief, () -> proof.runAsSystem(agreeing));
        assertThat(Actors.as(clerk, () -> proof.get(agreeing)).status()).isEqualTo("REVIEWED");

        // a voucher finalised without a journal in the general ledger
        var missingDay = LocalDate.of(YEAR, 3, 12);
        var dv = approvedVoucher("700.00");
        jdbc.sql("UPDATE ap.disbursement_voucher SET approved_at = :at, journal_id = NEWID() WHERE public_id = :id")
                .param("at", DailyPostingProof.utc(missingDay).plusHours(3)).param("id", dv).update();
        Actors.as(chief, () -> proof.runAsSystem(missingDay));
        var m = Actors.as(clerk, () -> proof.get(missingDay));
        assertThat(m.documents()).isEqualTo(1);
        assertThat(m.missingJournals()).isEqualTo(1);
        assertThat(m.agrees()).isFalse();
        assertThat(m.items()).filteredOn(i -> i.kind().equals("MISSING_JOURNAL")).singleElement().satisfies(i -> {
            assertThat(i.document()).startsWith("Disbursement voucher DV-");
            assertThat(i.path()).startsWith("/payables?id=");
        });
        assertThat(proof.notAgreeing(LocalDate.of(YEAR, 3, 20))).anySatisfy(i -> assertThat(i.text()).contains("1 document(s) without a posted journal"));
        assertThat(Actors.as(clerk, () -> proof.list(agreeing, missingDay))).hasSize(3);

        // "Run now" by an accountant: the same accountant may not review it
        var yesterday = today.minusDays(1);
        var run = Actors.as(accountant, () -> proof.runNow(yesterday));
        assertThatThrownBy(() -> Actors.as(accountant, () -> proof.review(yesterday, "Checked", run.rowVersion()))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("another accountant");
        assertThat(Actors.as(chief, () -> proof.review(yesterday, "Checked against the vouchers of the day", run.rowVersion())).reviewedBy()).isNotNull();
        assertThatThrownBy(() -> Actors.as(accountant, () -> proof.runNow(today.plusDays(1)))).isInstanceOf(Errors.RuleViolation.class);
        var now = Actors.as(accountant, () -> proof.runNow(today));
        assertThatThrownBy(() -> Actors.as(chief, () -> proof.review(today, "x", now.rowVersion()))).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("after it has ended");
        // the job runs the days not yet run after they ended and not reviewed
        assertThat(proof.dueDays(LocalDate.of(YEAR, 3, 13), 3)).isEmpty();
        assertThat(proof.dueDays(LocalDate.of(YEAR, 3, 15), 3)).containsExactly(LocalDate.of(YEAR, 3, 13), LocalDate.of(YEAR, 3, 14));

        // a journal back-dated to a proved day: the job proves that day (and the later ones) again, and the changed figures clear the review
        post(agreeing, "80.00", null);
        assertThat(proof.dueDays(LocalDate.of(YEAR, 3, 13), 3)).contains(agreeing, differing, missingDay);
        Actors.as(chief, () -> proof.runAsSystem(agreeing));
        var again = Actors.as(clerk, () -> proof.get(agreeing));
        assertThat(again.reviewedBy()).isNull();
        assertThat(again.agrees()).isFalse();
        assertThat(again.runs()).isEqualTo(3);
    }

    /** Moves an amount within the supplier's control account (Dr and Cr, both naming the supplier). */
    private void reclass(LocalDate date, String amount) {
        var a = new BigDecimal(amount);
        Actors.as(chief, () -> tx.execute(s -> posting.post(new PostingApi.PostingRequest(VoucherService.MODULE, null, null, null, null, date, date, false,
                "AP reclass " + sfx, List.of(new PostingApi.Line(apControl, "OPERATING", office, a, null, "Reclass (synthetic)", "SUPPLIER", supplierCode),
                        new PostingApi.Line(apControl, "OPERATING", office, null, a, "Reclass (synthetic)", "SUPPLIER", supplierCode))))));
    }

    @Test
    void theSummaryOfGlPostingsTotalsTheJournalsByAccountDayAndSource() {
        var d1 = LocalDate.of(YEAR, 4, 6);
        var d2 = LocalDate.of(YEAR, 4, 7);
        post(d1, "300.00", null);
        post(d2, "450.00", "50.00");
        var s = Actors.as(accountant, () -> reports.summary(d1, d2, "OPERATING", "ALL", null, null));
        var journalTotal = jdbc.sql("SELECT SUM(total_debit) FROM acct.journal WHERE status IN ('POSTED', 'REVERSED') AND posting_date BETWEEN :f AND :t")
                .param("f", d1).param("t", d2).query(BigDecimal.class).single();
        assertThat(s.debit()).isEqualByComparingTo(journalTotal);
        assertThat(s.credit()).isEqualByComparingTo(journalTotal);
        assertThat(s.balanced()).isTrue();
        assertThat(s.accounts()).filteredOn(a -> a.accountCode().equals(apControl)).singleElement()
                .satisfies(a -> assertThat(a.net()).isEqualByComparingTo("-750.00"));
        assertThat(s.days()).extracting(ApLedgerReports.DayTotal::date).contains(d1, d2);
        assertThat(s.sources()).extracting(ApLedgerReports.SourceTotal::sourceName).contains("Accounts payable");
        assertThat(s.journals()).allSatisfy(j -> assertThat(j.path()).startsWith("/journals?id="));
        assertThat(s.journalCount()).isEqualTo(s.journals().size());
        // the payables source holds these journals too; every module needs the journal permission
        assertThat(Actors.as(clerk, () -> reports.summary(d1, d2, "OPERATING", "PAYABLES", null, null)).debit()).isEqualByComparingTo(journalTotal);
        assertThatThrownBy(() -> Actors.as(clerk, () -> reports.summary(d1, d2, null, "ALL", null, null))).isInstanceOf(Errors.Forbidden.class);
        assertThat(Actors.as(clerk, () -> reports.summaryCsv(s))).contains(apControl).contains("Posting date");
        // printed through its template's data source
        var printed = Actors.as(accountant, () -> documents.data(ApLedgerDocuments.SUMMARY, d1 + ":" + d2, Map.of("fund", "OPERATING", "source", "ALL")));
        assertThat(printed.get("totalDebit")).isEqualTo(ph.gov.pcso.fas.documents.DocumentFormat.amount(journalTotal));
        assertThat(printed.get("journalCount")).isEqualTo(s.journalCount());
    }

    @Test
    void confirmationLettersGoOutInBatchesAndTheSuppliersRepliesAreFollowedUp() {
        var dv = approvedVoucher("4800.00");
        // an adjustment in the books not on a voucher: a reconciling difference
        post(today, "100.00", null);
        var b = Actors.as(clerk, () -> confirmations.balance(supplier, today));
        var net = Actors.as(clerk, () -> vouchers.get(dv)).netAmount();
        assertThat(b.balanceBooks()).isEqualByComparingTo(net.add(new BigDecimal("100.00")));
        assertThat(b.openItemsTotal()).isEqualByComparingTo(net);
        assertThat(b.difference()).isEqualByComparingTo("100.00");
        assertThat(b.items()).extracting(SupplierConfirmations.OpenItem::kind).containsExactly("VOUCHER");
        // as of yesterday the voucher's journal (posted today) was not in the books: neither balance nor open item
        var before = Actors.as(clerk, () -> confirmations.balance(supplier, today.minusDays(1)));
        assertThat(before.balanceBooks()).isEqualByComparingTo("0.00");
        assertThat(before.items()).isEmpty();
        // TOR 14.1: the payables records against the control account today: the adjustment is the difference
        assertThat(Actors.as(clerk, () -> reports.ledger(today, today, null, null, null)).controls()).filteredOn(c -> c.accountCode().equals(apControl))
                .singleElement().satisfies(c -> {
                    assertThat(c.subsidiary()).isEqualByComparingTo(net);
                    assertThat(c.difference()).isEqualByComparingTo("100.00");
                });
        assertThat(Actors.as(clerk, () -> confirmations.balances(today, b.balanceBooks()))).extracting(SupplierConfirmations.Balance::supplierCode)
                .contains(supplierCode);

        // a batch for the chosen supplier, numbered and e-mailed with its private link
        var batch = Actors.as(clerk, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(today, today, List.of(supplier), null, true)));
        assertThat(batch.letters()).singleElement().satisfies(l -> {
            assertThat(l.letterNo()).startsWith("CL-");
            assertThat(l.difference()).isEqualByComparingTo(b.difference());
        });
        var letter = Actors.as(clerk, () -> confirmations.get(batch.letters().getFirst().id()));
        assertThat(letter.status()).isEqualTo("SENT");
        assertThat(letter.emailStatus()).isEqualTo("SENT");
        assertThat(letter.emailSimulated()).isTrue();
        assertThat(letter.registerStatus()).isEqualTo("OUTSTANDING");
        assertThat(letter.onlineLink()).contains("/supplier-confirmation/");
        // staff who do not send letters see neither the private link nor print it (they could answer as the supplier)
        var reader = user(new IdentityFixtures(ctx), "Disbursing Officer", "DISBURSING_OFFICER");
        assertThat(Actors.as(reader, () -> confirmations.get(letter.id())).onlineLink()).isNull();
        assertThat(Actors.as(reader, () -> confirmations.printData(letter.id(), null, "x")).get("hasOnlineLink")).isEqualTo(false);
        assertThatThrownBy(() -> Actors.as(clerk, () -> confirmations.printData(supplier, "31/12/2026", "x"))).isInstanceOf(Errors.RuleViolation.class);
        // the same date is not confirmed twice; accountants without the permission cannot prepare letters
        assertThat(Actors.as(clerk, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(today, today, List.of(supplier), null, false))).skipped())
                .singleElement().asString().contains(letter.letterNo());
        assertThatThrownBy(() -> Actors.as(controller, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(today, today, List.of(supplier), null,
                false)))).isInstanceOf(Errors.Forbidden.class);

        // the printed letter: number, balance per books, link and QR code
        var printed = Actors.as(clerk, () -> confirmations.printData(letter.id(), null, "AP Clerk"));
        assertThat(printed.get("letterNo")).isEqualTo(letter.letterNo());
        assertThat(printed.get("balancePerBooks")).isEqualTo(ph.gov.pcso.fas.documents.DocumentFormat.amount(b.balanceBooks()));
        assertThat((String) printed.get("qrImage")).startsWith("data:image/png;base64,");

        // the supplier replies online, by its link
        var token = letter.onlineLink().substring(letter.onlineLink().lastIndexOf('/') + 1);
        assertThat(confirmations.online("x".repeat(43))).isNull();
        var online = confirmations.online(token);
        assertThat(online.balance()).isEqualTo(ph.gov.pcso.fas.documents.DocumentFormat.amount(b.balanceBooks()));
        assertThat(online.hasDifference()).isTrue();
        // the same open items, total and difference as the printed letter
        assertThat(online.items()).singleElement().satisfies(i -> assertThat(i.amount()).isEqualByComparingTo(net));
        assertThat(online.openItemsTotal()).isEqualTo(ph.gov.pcso.fas.documents.DocumentFormat.amount(net));
        assertThat(online.difference()).isEqualTo("100.00");
        assertThat(ConfirmationPage.html(online, null, null)).contains("<form method=\"post\"").contains(letter.letterNo()).contains("Total open items")
                .contains(online.items().getFirst().docNo());
        var views = jdbc.sql("SELECT view_count FROM ap.confirmation_letter WHERE public_id = :id").param("id", letter.id()).query(Integer.class).single();
        confirmations.online(token, false);
        assertThat(jdbc.sql("SELECT view_count FROM ap.confirmation_letter WHERE public_id = :id").param("id", letter.id()).query(Integer.class).single())
                .isEqualTo(views);
        assertThatThrownBy(() -> confirmations.replyOnline(token, new SupplierConfirmations.ReplyInput("DISPUTED", b.balanceBooks().add(new BigDecimal("200.00")), null, null,
                "Ana Supplier, AR head", "ONLINE", null))).isInstanceOf(Errors.RuleViolation.class);
        confirmations.replyOnline(token, new SupplierConfirmations.ReplyInput("DISPUTED", b.balanceBooks().add(new BigDecimal("200.00")),
                "Our invoice SI-77 of 200.00 is not in your balance", "SOA-" + sfx, "Ana Supplier, AR head", "ONLINE", null));
        assertThatThrownBy(() -> confirmations.replyOnline(token, new SupplierConfirmations.ReplyInput("AGREED", null, null, null, "Ana", "ONLINE", null)))
                .isInstanceOf(Errors.Conflict.class);
        var replied = Actors.as(clerk, () -> confirmations.get(letter.id()));
        assertThat(replied.registerStatus()).isEqualTo("DISPUTED");
        assertThat(replied.replyDifference()).isEqualByComparingTo("200.00");
        assertThat(replied.replyRecordedBy()).isEqualTo("The supplier, online");
        assertThat(confirmations.openDifferences()).anySatisfy(i -> assertThat(i.text()).contains(letter.letterNo()));
        assertThat(Actors.as(clerk, () -> confirmations.resolve(letter.id(), "SI-77 received after the cut-off; vouchered in the next month")).registerStatus())
                .isEqualTo("RESOLVED");

        // a printed letter whose reply the clerk records
        var earlier = today.minusDays(1);
        var printedLetter = Actors.as(clerk, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(earlier, today, List.of(supplier), null, false)))
                .letters().getFirst();
        assertThat(printedLetter.status()).isEqualTo("PREPARED");
        // its link is not live until it goes out
        var printedToken = printedLetter.onlineLink().substring(printedLetter.onlineLink().lastIndexOf('/') + 1);
        assertThat(confirmations.online(printedToken)).isNull();
        assertThatThrownBy(() -> confirmations.replyOnline(printedToken, new SupplierConfirmations.ReplyInput("AGREED", null, null, null, "Ana", "ONLINE",
                null))).isInstanceOf(Errors.NotFound.class);
        Actors.as(clerk, () -> confirmations.markSent(printedLetter.id()));
        // an e-mail still waiting when the reply arrives does not go out
        jdbc.sql("UPDATE ap.confirmation_letter SET email_status = 'PENDING' WHERE public_id = :id").param("id", printedLetter.id()).update();
        assertThatThrownBy(() -> Actors.as(clerk, () -> confirmations.recordReply(printedLetter.id(), new SupplierConfirmations.ReplyInput("AGREED", null, null,
                null, "Ana Supplier", "FAX", today)))).isInstanceOf(Errors.RuleViolation.class);
        assertThat(Actors.as(clerk, () -> confirmations.recordReply(printedLetter.id(), new SupplierConfirmations.ReplyInput("AGREED", null, null, null,
                "Ana Supplier, AR head", "MAIL", today))).registerStatus()).isEqualTo("AGREED");
        assertThat(Actors.as(clerk, () -> confirmations.get(printedLetter.id())).emailStatus()).isNotEqualTo("PENDING");
        assertThatThrownBy(() -> Actors.as(clerk, () -> confirmations.send(printedLetter.id(), "ar@example.test"))).isInstanceOf(Errors.Conflict.class);

        // an unanswered letter gets a second request after the set number of days
        var older = today.minusDays(2);
        var unanswered = Actors.as(clerk, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(older, today, List.of(supplier), null, true)))
                .letters().getFirst();
        jdbc.sql("UPDATE ap.confirmation_letter SET last_request_at = :at WHERE public_id = :id").param("at", LocalDateTime.now().minusDays(40))
                .param("id", unanswered.id()).update();
        assertThat(Actors.as(clerk, () -> confirmations.get(unanswered.id())).secondRequestDue()).isTrue();
        assertThat(Actors.as(clerk, () -> confirmations.secondRequests())).isGreaterThanOrEqualTo(1);
        var second = Actors.as(clerk, () -> confirmations.get(unanswered.id()));
        assertThat(second.requests()).isEqualTo(2);
        assertThat(second.emailStatus()).isEqualTo("SENT");

        // a letter without an e-mail address: its second request is printed, and then no longer due
        var mailed = Actors.as(clerk, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(today.minusDays(3), today, List.of(supplier), null,
                false))).letters().getFirst();
        Actors.as(clerk, () -> confirmations.markSent(mailed.id()));
        jdbc.sql("UPDATE ap.confirmation_letter SET email = NULL, last_request_at = :at WHERE public_id = :id").param("at", LocalDateTime.now().minusDays(40))
                .param("id", mailed.id()).update();
        assertThat(Actors.as(clerk, () -> confirmations.get(mailed.id())).secondRequestDue()).isTrue();
        assertThat(Actors.as(clerk, () -> confirmations.printData(mailed.id(), null, "x")).get("secondRequest")).isEqualTo("SECOND REQUEST");
        var printedSecond = Actors.as(clerk, () -> confirmations.secondRequest(mailed.id(), null));
        assertThat(printedSecond.requests()).isEqualTo(2);
        assertThat(printedSecond.secondRequestDue()).isFalse();
        assertThatThrownBy(() -> Actors.as(clerk, () -> confirmations.secondRequest(mailed.id(), null))).isInstanceOf(Errors.Conflict.class);
        assertThatThrownBy(() -> Actors.as(clerk, () -> confirmations.cancel(mailed.id(), "x", printedSecond.rowVersion() + 5)))
                .isInstanceOf(Errors.Conflict.class);
        Actors.as(clerk, () -> confirmations.cancel(mailed.id(), "Sent to the wrong address (synthetic)", printedSecond.rowVersion()));

        // the register: sent, replied, agreed, disputed and outstanding
        var register = Actors.as(clerk, () -> confirmations.register(today, today, null));
        assertThat(register.items()).extracting(SupplierConfirmations.Letter::letterNo).contains(letter.letterNo(), printedLetter.letterNo(), unanswered.letterNo());
        assertThat(register.agreed()).isGreaterThanOrEqualTo(1);
        assertThat(register.disputed()).isGreaterThanOrEqualTo(1);
        assertThat(register.outstanding()).isGreaterThanOrEqualTo(1);
        assertThat(Actors.as(clerk, () -> confirmations.register(today, today, "OUTSTANDING")).items()).extracting(SupplierConfirmations.Letter::letterNo)
                .containsOnly(unanswered.letterNo());
        assertThat(Actors.as(clerk, () -> confirmations.registerCsv(register))).contains(letter.letterNo()).contains("Disputed, resolved");
        // a withdrawn letter
        assertThat(Actors.as(clerk, () -> confirmations.cancel(unanswered.id(), "Supplier merged into another (synthetic)")).registerStatus())
                .isEqualTo("CANCELLED");
    }

    /**
     * As on a new installation (no AP_CONFIRMATION series, no approved templates): letters are still numbered and printed,
     * from the series the system creates with its placeholder format and the built-in placeholder layouts. Everything in
     * a transaction rolled back at the end, so the set-up other tests use is untouched.
     */
    @Test
    void withNothingSetUpLettersAreNumberedAndPrintedInPlaceholderFormats() {
        var letterDate = LocalDate.of(2003, 3, 31);
        var docs = new ph.gov.pcso.fas.documents.internal.DocumentFixtures(ctx);
        var fx = new IdentityFixtures(ctx);
        var maker = user(fx, "Config Maker", "CONFIG_MAKER");
        var checker = user(fx, "Config Approver", "CONFIG_APPROVER");
        tx.executeWithoutResult(s -> {
            s.setRollbackOnly();
            jdbc.sql("UPDATE cfg.number_series SET code = CONCAT('ZZ', LEFT(REPLACE(CONVERT(NVARCHAR(36), NEWID()), '-', ''), 20)) WHERE code = 'AP_CONFIRMATION'")
                    .update();
            jdbc.sql("UPDATE cfg.config_version SET status = 'WITHDRAWN' WHERE config_key = 'numbering.AP_CONFIRMATION.format'").update();
            jdbc.sql("""
                    UPDATE doc.template_version SET status = 'REJECTED' WHERE document_type IN ('SUPPLIER_CONFIRMATION', 'GL_POSTINGS_SUMMARY')
                       AND status IN ('APPROVED', 'SUPERSEDED')""").update();

            var batch = Actors.as(clerk, () -> confirmations.prepare(new SupplierConfirmations.BatchInput(letterDate, letterDate, List.of(supplier), null,
                    false)));
            var letter = batch.letters().getFirst();
            assertThat(letter.letterNo()).isEqualTo("CL-2003-00001");
            assertThat(jdbc.sql("SELECT name, reset_policy, created_by FROM cfg.number_series WHERE code = 'AP_CONFIRMATION'")
                    .query((rs, n) -> rs.getString(1) + "|" + rs.getString(2) + "|" + rs.getObject(3)).single())
                    .isEqualTo("Supplier confirmation letters (placeholder format)|YEARLY|null");

            var first = docs.print(clerk, SupplierConfirmations.DOCUMENT_TYPE, letter.id().toString(), Map.of());
            assertThat(first.templateVersion()).isZero();
            assertThat(first.copyNo()).isEqualTo(1);
            assertThat(first.html()).contains(ph.gov.pcso.fas.documents.internal.DocumentFixtures.PLACEHOLDER_NOTE).contains("CL-2003-00001");
            assertThat(docs.print(clerk, SupplierConfirmations.DOCUMENT_TYPE, letter.id().toString(), Map.of()).copyNo()).isEqualTo(2);
            var summary = docs.print(accountant, ApLedgerDocuments.SUMMARY, letterDate + ":" + letterDate, Map.of("fund", "OPERATING", "source", "ALL"));
            assertThat(summary.templateVersion()).isZero();
            assertThat(summary.html()).contains(ph.gov.pcso.fas.documents.internal.DocumentFixtures.PLACEHOLDER_NOTE);

            // an approved template always wins over the placeholder
            docs.approved(maker, checker, SupplierConfirmations.DOCUMENT_TYPE, "Supplier confirmation (test)", "<p>PCSO LETTER {{letterNo}}</p>", "test");
            var approved = docs.print(clerk, SupplierConfirmations.DOCUMENT_TYPE, letter.id().toString(), Map.of());
            assertThat(approved.templateVersion()).isPositive();
            assertThat(approved.html()).contains("PCSO LETTER CL-2003-00001").doesNotContain(ph.gov.pcso.fas.documents.internal.DocumentFixtures.PLACEHOLDER_NOTE);
        });
    }
}
