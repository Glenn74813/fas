package ph.gov.pcso.fas.cashmanagement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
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
import ph.gov.pcso.fas.identity.internal.IdentityFixtures;
import ph.gov.pcso.fas.organization.ReportingDimensions;
import ph.gov.pcso.fas.organization.internal.OrgFixtures;
import ph.gov.pcso.fas.shared.error.DomainException;
import ph.gov.pcso.fas.shared.error.Errors;
import ph.gov.pcso.fas.support.Actors;
import ph.gov.pcso.fas.support.SqlServerIntegrationTest;
import ph.gov.pcso.fas.systemconfiguration.internal.ConfigTestSupport;
import ph.gov.pcso.fas.workflow.internal.WorkflowFixtures;

/**
 * Increment 86, collections and deposits (TOR 10.2.1-10.2.9) as a COA auditor and PCSO's cashiers check them: the
 * cashier's session with change and the closing cash count; postdated, stale and partial payments refused; receipts
 * assigned and reassigned to a depository bank account with the reason kept; deposit slips with bills and coins,
 * checks and the bank's validation; deposits in transit; the summary per fund, nature and type; the acknowledgment
 * receipt for non-sales collections. Accounts, natures and formats are synthetic.
 */
@Tag("TOR-10.2.1")
@Tag("TOR-10.2.2")
@Tag("TOR-10.2.3")
@Tag("TOR-10.2.4")
@Tag("TOR-10.2.5")
@Tag("TOR-10.2.6")
@Tag("TOR-10.2.7")
@Tag("TOR-10.2.8")
@Tag("TOR-10.2.9")
class CollectionDeskIT extends SqlServerIntegrationTest {

    @Autowired
    ApplicationContext ctx;
    @Autowired
    BankAccountService banks;
    @Autowired
    CollectionService collections;
    @Autowired
    CollectionDesk desk;
    @Autowired
    JdbcClient jdbc;

    long collector, cashier, otherCashier, treasuryOfficer, treasurer, chief, controller;
    String sfx, bankGl, nature, nature2;
    UUID unit;
    LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Manila"));

    @BeforeEach
    void setUp() {
        var fx = new IdentityFixtures(ctx);
        collector = fx.user("Desk Collecting Officer");
        cashier = fx.user("Desk Cashier");
        otherCashier = fx.user("Desk Other Cashier");
        treasuryOfficer = fx.user("Desk Treasury Officer");
        treasurer = fx.user("Desk Treasurer");
        chief = fx.user("Desk Chief Accountant");
        controller = fx.user("Desk Controller");
        fx.activeGrant(collector, "COLLECTING_OFFICER");
        fx.activeGrant(cashier, "CASHIER");
        fx.activeGrant(otherCashier, "CASHIER");
        fx.activeGrant(treasuryOfficer, "TREASURY_OFFICER");
        fx.activeGrant(treasurer, "TREASURER");
        fx.activeGrant(chief, "CHIEF_ACCOUNTANT");
        fx.activeGrant(controller, "CONTROLLER");
        var acct = new AccountingFixtures(ctx);
        acct.ensureConfig();
        synchronized (CashIT.class) {
            if (jdbc.sql("SELECT COUNT(*) FROM cfg.number_series WHERE code = 'CASH_RECEIPT'").query(Long.class).single() == 0) {
                var maker = fx.user("Config Maker");
                var approver = fx.user("Config Approver");
                fx.activeGrant(maker, "CONFIG_MAKER");
                fx.activeGrant(approver, "CONFIG_APPROVER");
                var cfg = new ConfigTestSupport(ctx);
                cfg.series(maker, approver, CollectionService.OP_SERIES, "Orders of payment", "ORDER_OF_PAYMENT", "OP-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
                cfg.series(maker, approver, CollectionService.RECEIPT_SERIES, "Receipts", "CASH_RECEIPT", "AR-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
                cfg.series(maker, approver, CollectionService.DEPOSIT_SERIES, "Deposit slips", "DEPOSIT_SLIP", "DS-{YYYY}-{SEQ:6}", AccountingFixtures.EPOCH);
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.fiscal_year WHERE year_no = :y").param("y", today.getYear()).query(Long.class).single() == 0) {
                acct.year(chief, today.getYear());
                acct.openYear(chief, today.getYear());
            }
            if (jdbc.sql("SELECT COUNT(*) FROM acct.account WHERE code = :c").param("c", CashIT.UNDEPOSITED).query(Long.class).single() == 0) {
                acct.rule(chief, controller, "COLLECTION", "UNDEPOSITED", "OPERATING", null,
                        acct.account(controller, CashIT.UNDEPOSITED, "ASSET", null, true, false, null));
            }
        }
        sfx = Long.toString(System.nanoTime() % 1_000_000);
        unit = new OrgFixtures(ctx).unit(chief, "CD" + sfx, AccountingFixtures.EPOCH);
        bankGl = acct.account(controller, "1D" + sfx, "ASSET", null, true, false, null);
        nature = "DSK_" + sfx;
        nature2 = "DSL_" + sfx;
        acct.rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature, acct.account(controller, "4D" + sfx, "INCOME", null, true, false, null));
        acct.rule(chief, controller, "COLLECTION", "REVENUE", "OPERATING", nature2, acct.account(controller, "4E" + sfx, "INCOME", null, true, false, null));
    }

    static final String SHORTAGE_GL = "10399DSK", OVERAGE_GL = "40699DSK";

    /** Shortages to a receivable from the officer, overages to miscellaneous income (as PCSO maps them; synthetic codes). */
    private void varianceRules() {
        var acct = new AccountingFixtures(ctx);
        synchronized (CashIT.class) {
            for (var r : List.of(new String[] {"OFFICER_SHORTAGE", SHORTAGE_GL, "ASSET"}, new String[] {"OVERAGE", OVERAGE_GL, "INCOME"})) {
                if (jdbc.sql("SELECT COUNT(*) FROM acct.posting_rule WHERE event_type = 'COLLECTION' AND account_role = :r AND (fund_code IS NULL OR fund_code = 'OPERATING')")
                        .param("r", r[0]).query(Long.class).single() == 0) {
                    acct.rule(chief, controller, "COLLECTION", r[0], "OPERATING", null, acct.account(controller, r[1], r[2], null, true, false, null));
                }
            }
        }
    }

    private List<Object[]> journalLines(UUID journal) {
        return jdbc.sql("""
                SELECT a.code, l.debit, l.credit FROM acct.journal_line l JOIN acct.journal j ON j.id = l.journal_id JOIN acct.account a ON a.id = l.account_id
                WHERE j.public_id = :j ORDER BY l.line_no""").param("j", journal).query((rs, n) -> new Object[] {rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3)}).list();
    }

    private String postingRule(String role) {
        return jdbc.sql("""
                SELECT TOP 1 account_code FROM acct.posting_rule WHERE event_type = 'COLLECTION' AND account_role = :r AND (fund_code IS NULL OR fund_code = 'OPERATING')
                  AND subtype IS NULL ORDER BY CASE WHEN fund_code IS NULL THEN 1 ELSE 0 END, effective_from DESC""").param("r", role).query(String.class).single();
    }

    @Test
    void shortageAndOverageArePostedOnTheSupervisorsApproval() {
        varianceRules();
        var variances = ctx.getBean(CashVarianceRepository.class);
        // a 20-peso shortage: waiting for the supervisor; the cashier cannot approve it
        var s1 = Actors.as(cashier, () -> desk.open(new BigDecimal("1000.00")));
        pay(cashier, order(nature, "500.00"), "500.00", cash("500.00"));
        var short1 = Actors.as(cashier, () -> desk.close(s1.id(), List.of(new CollectionDesk.Pieces(new BigDecimal("500"), 2),
                new CollectionDesk.Pieces(new BigDecimal("100"), 4), new CollectionDesk.Pieces(new BigDecimal("20"), 4)), "A 20-peso bill short"));
        assertThat(short1.variance()).isEqualByComparingTo("-20");
        assertThat(short1.varianceStatus()).isEqualTo("PENDING_APPROVAL");
        assertThat(short1.varianceFundCode()).isEqualTo("OPERATING");
        var wf = new WorkflowFixtures(ctx);
        assertThatThrownBy(() -> wf.approve(CollectionDesk.VARIANCE_WORKFLOW, s1.id(), cashier)).isInstanceOf(DomainException.class);
        wf.approve(CollectionDesk.VARIANCE_WORKFLOW, s1.id(), treasurer);
        var posted = Actors.as(treasurer, () -> desk.sessionById(s1.id()));
        assertThat(posted.varianceStatus()).isEqualTo("POSTED");
        assertThat(posted.varianceJournalNo()).isNotBlank();
        var variance = jdbc.sql("SELECT v.kind, v.amount, v.journal_id, v.status FROM cash.cash_variance v JOIN cash.cashier_session s ON s.cash_variance_id = v.id WHERE s.public_id = :p")
                .param("p", s1.id()).query((rs, n) -> new Object[] {rs.getString(1), rs.getBigDecimal(2), rs.getObject(3, UUID.class), rs.getString(4)}).single();
        assertThat(variance[0]).isEqualTo("SHORTAGE");
        assertThat((BigDecimal) variance[1]).isEqualByComparingTo("20");
        var lines = journalLines((UUID) variance[2]);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)[0]).isEqualTo(postingRule("OFFICER_SHORTAGE"));
        assertThat((BigDecimal) lines.get(0)[1]).isEqualByComparingTo("20");
        assertThat(lines.get(1)[0]).isEqualTo(postingRule("UNDEPOSITED"));
        assertThat((BigDecimal) lines.get(1)[2]).isEqualByComparingTo("20");
        var printed = Actors.as(cashier, () -> ctx.getBean(CollectionDeskDocuments.class).data("CASHIER_CASH_COUNT", s1.id().toString(), Map.of()));
        assertThat((String) printed.get("varianceAccounting")).startsWith("Charged to the cashier as a receivable, journal ").contains(posted.varianceJournalNo());
        // the shortage is then open for restitution or relief like any recorded shortage
        assertThat(variances.findAllByOrderByCountDateDescIdDesc()).anyMatch(v -> v.getJournalId().equals(variance[2]));

        // an overage: posted to income on approval; a refused one posts nothing
        var s2 = Actors.as(cashier, () -> desk.open(BigDecimal.ZERO));
        pay(cashier, order(nature, "100.00"), "100.00", cash("100.00"));
        Actors.as(cashier, () -> desk.close(s2.id(), List.of(new CollectionDesk.Pieces(new BigDecimal("100"), 1), new CollectionDesk.Pieces(new BigDecimal("5"), 1)),
                "Five pesos over; payor left without the change"));
        wf.approve(CollectionDesk.VARIANCE_WORKFLOW, s2.id(), treasurer);
        var over = Actors.as(treasurer, () -> desk.sessionById(s2.id()));
        assertThat(over.varianceStatus()).isEqualTo("POSTED");
        var overJournal = jdbc.sql("SELECT v.journal_id FROM cash.cash_variance v JOIN cash.cashier_session s ON s.cash_variance_id = v.id WHERE s.public_id = :p")
                .param("p", s2.id()).query(UUID.class).single();
        var overLines = journalLines(overJournal);
        assertThat(overLines.get(0)[0]).isEqualTo(postingRule("UNDEPOSITED"));
        assertThat(overLines.get(1)[0]).isEqualTo(postingRule("OVERAGE"));
        assertThat((BigDecimal) overLines.get(1)[2]).isEqualByComparingTo("5");

        var s3 = Actors.as(cashier, () -> desk.open(BigDecimal.ZERO));
        pay(cashier, order(nature, "100.00"), "100.00", cash("100.00"));
        Actors.as(cashier, () -> desk.close(s3.id(), List.of(new CollectionDesk.Pieces(new BigDecimal("50"), 1)), "Recounting tomorrow"));
        wf.reject(CollectionDesk.VARIANCE_WORKFLOW, s3.id(), treasurer, "Recount first");
        var refused = Actors.as(treasurer, () -> desk.sessionById(s3.id()));
        assertThat(refused.varianceStatus()).isEqualTo("REJECTED");
        assertThat(jdbc.sql("SELECT cash_variance_id FROM cash.cashier_session WHERE public_id = :p").param("p", s3.id()).query(Long.class).optional()).isEmpty();
    }

    private BankAccountService.View openBank(String code, String fund) {
        var req = Actors.as(treasuryOfficer, () -> banks.requestOpen(new BankAccountService.Spec(code, "Land Bank", "Diliman",
                "PCSO " + code, "0012" + Math.abs(code.hashCode()), "CURRENT", fund, unit, bankGl), "new account"));
        new WorkflowFixtures(ctx).approve(BankAccountService.WORKFLOW, req.id(), treasurer);
        return Actors.as(treasurer, () -> banks.list()).stream().filter(b -> b.code().equals(code)).findFirst().orElseThrow();
    }

    private CollectionService.OpView order(String... natureAmount) {
        var lines = new ArrayList<CollectionService.OpLineInput>();
        for (int i = 0; i < natureAmount.length; i += 2) {
            lines.add(new CollectionService.OpLineInput(natureAmount[i], "Charge " + i, new BigDecimal(natureAmount[i + 1])));
        }
        return Actors.as(collector, () -> collections.issueOrder(new CollectionService.OpInput("OPERATING", unit, "Maria Santos " + sfx, "Pasig City",
                "123-456-789-00000", null, lines)));
    }

    private static CollectionService.PaymentInput cash(String amount) {
        return new CollectionService.PaymentInput("CASH", new BigDecimal(amount), null, null, null);
    }

    private static CollectionService.PaymentInput check(String amount, String no, LocalDate date) {
        return new CollectionService.PaymentInput("CHECK", new BigDecimal(amount), no, "Metrobank", date);
    }

    private CollectionService.ReceiptView pay(long who, CollectionService.OpView op, String tendered, CollectionService.PaymentInput... payments) {
        return Actors.as(who, () -> collections.issueReceipt(op.opNo(), List.of(payments), tendered == null ? null : new BigDecimal(tendered)));
    }

    private static String code(Throwable t) {
        return t instanceof DomainException d ? d.violations().stream().map(DomainException.Violation::code).findFirst().orElse(d.code()) : "";
    }

    /** TOR 10.2.1, 10.2.4: the session, the change, refused payments and the closing count with its shortage. */
    @Test
    void counterSessionChangeAndCashCount() {
        var opened = Actors.as(cashier, () -> desk.open(new BigDecimal("1000.00")));
        assertThat(opened.status()).isEqualTo("OPEN");
        assertThat(opened.openedHow()).isEqualTo("MANUAL");
        assertThat(Actors.as(cashier, () -> desk.current()).session().id()).isEqualTo(opened.id());
        assertThatThrownBy(() -> Actors.as(cashier, () -> desk.open(BigDecimal.ZERO))).isInstanceOf(Errors.Conflict.class);

        // cash with change: 2,000 handed over for 1,500
        var first = pay(cashier, order(nature, "1500.00"), "2000.00", cash("1500.00"));
        var row = Actors.as(cashier, () -> desk.receipts(today, today, null, null, null)).stream().filter(r -> r.id().equals(first.id())).findFirst().orElseThrow();
        assertThat(row.cashTendered()).isEqualByComparingTo("2000");
        assertThat(row.changeGiven()).isEqualByComparingTo("500");
        assertThat(row.cashierName()).isEqualTo("Desk Cashier");

        // refused: postdated and stale checks, tendered cash below the cash part, change on a check, a partial payment
        var op = order(nature, "800.00");
        assertThat(code(catchThrowable(() -> pay(cashier, op, null, check("800.00", "CHK-1", today.plusDays(3)))))).isEqualTo("CHECK_DATE");
        assertThat(code(catchThrowable(() -> pay(cashier, op, null, check("800.00", "CHK-1", today.minusDays(200)))))).isEqualTo("CHECK_DATE");
        assertThat(code(catchThrowable(() -> pay(cashier, op, "900.00", check("800.00", "CHK-1", today))))).isEqualTo("NO_CASH_PAYMENT");
        assertThat(code(catchThrowable(() -> pay(cashier, op, "400.00", cash("500.00"), check("300.00", "CHK-1", today))))).isEqualTo("TENDERED_SHORT");
        assertThat(code(catchThrowable(() -> pay(cashier, op, null, cash("700.00"))))).isEqualTo("AMOUNT_MISMATCH");
        // several checks and cash on one receipt
        pay(cashier, op, null, cash("500.00"), check("200.00", "CHK-1", today), check("100.00", "CHK-2", today.minusDays(10)));

        var session = Actors.as(cashier, () -> desk.current()).session();
        assertThat(session.receiptCount()).isEqualTo(2);
        assertThat(session.cashCollected()).isEqualByComparingTo("2000");
        assertThat(session.checkCollected()).isEqualByComparingTo("300");
        assertThat(session.cashOnHand()).isEqualByComparingTo("3000"); // 1,000 change fund + 2,000 cash
        assertThat(session.checksOnHandCount()).isEqualTo(2);

        // the count: 2,900 against 3,000; a shortage needs an explanation; only the cashier closes their session
        var counts = List.of(new CollectionDesk.Pieces(new BigDecimal("1000"), 2), new CollectionDesk.Pieces(new BigDecimal("500"), 1),
                new CollectionDesk.Pieces(new BigDecimal("100"), 4), new CollectionDesk.Pieces(new BigDecimal("50"), 0));
        assertThat(code(catchThrowable(() -> Actors.as(cashier, () -> desk.close(session.id(), counts, null))))).isEqualTo("EXPLANATION_REQUIRED");
        assertThat(code(catchThrowable(() -> Actors.as(cashier, () -> desk.close(session.id(), List.of(new CollectionDesk.Pieces(new BigDecimal("3"), 1)),
                "x"))))).isEqualTo("UNKNOWN_DENOMINATION");
        assertThatThrownBy(() -> Actors.as(otherCashier, () -> desk.close(session.id(), counts, "not mine"))).isInstanceOf(Errors.RuleViolation.class);
        var closed = Actors.as(cashier, () -> desk.close(session.id(), counts, "A 100-peso bill short; reported to the Treasurer"));
        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(closed.countedCash()).isEqualByComparingTo("2900");
        assertThat(closed.expectedCash()).isEqualByComparingTo("3000");
        assertThat(closed.variance()).isEqualByComparingTo("-100");
        assertThat(closed.counts()).hasSize(3);
        assertThatThrownBy(() -> Actors.as(cashier, () -> desk.close(session.id(), counts, "again"))).isInstanceOf(Errors.Conflict.class);
        // a closed count is kept as counted
        assertThatThrownBy(() -> jdbc.sql("UPDATE cash.cashier_session SET counted_cash = 3000 WHERE public_id = :p").param("p", session.id()).update())
                .hasMessageContaining("closed cashier session");
        var printed = Actors.as(cashier, () -> ctx.getBean(CollectionDeskDocuments.class).data("CASHIER_CASH_COUNT", session.id().toString(), Map.of()));
        assertThat(printed).containsEntry("varianceLabel", "Shortage").containsEntry("variance", "100.00").containsEntry("countedCash", "2,900.00");

        // the next receipt opens a new session by itself
        pay(cashier, order(nature, "50.00"), "100.00", cash("50.00"));
        var next = Actors.as(cashier, () -> desk.current()).session();
        assertThat(next.id()).isNotEqualTo(session.id());
        assertThat(next.openedHow()).isEqualTo("AUTO");
        assertThat(next.cashOnHand()).isEqualByComparingTo("50");
        assertThat(Actors.as(treasurer, () -> desk.sessions(today, today))).extracting(CollectionDesk.SessionView::id).contains(session.id(), next.id());
    }

    /** TOR 10.2.2, 10.2.6, 10.2.7: assignment to a bank account, reassignment with a reason, the slip, its validation. */
    @Test
    void receiptsAssignedToBankAccountsAndDepositSlips() {
        var a = openBank("DA" + sfx, "OPERATING");
        var b = openBank("DB" + sfx, "OPERATING");
        var c = openBank("DC" + sfx, "CHARITY");
        var r1 = pay(cashier, order(nature, "1000.00"), null, cash("1000.00"));
        var r2 = pay(cashier, order(nature, "750.00"), null, cash("500.00"), check("250.00", "CHK-77" + sfx, today.minusDays(1)));
        var unassigned = Actors.as(cashier, () -> desk.receipts(today, today, "OPERATING", "UNASSIGNED", null));
        assertThat(unassigned).extracting(CollectionDesk.ReceiptRow::id).contains(r1.id(), r2.id());

        var assigned = Actors.as(cashier, () -> desk.assign(List.of(r1.id(), r2.id()), a.id(), null));
        assertThat(assigned).extracting(CollectionDesk.ReceiptRow::bankAccountCode).containsOnly(a.code());
        assertThat(Actors.as(cashier, () -> desk.receipts(today, today, null, null, a.id()))).extracting(CollectionDesk.ReceiptRow::id)
                .containsExactlyInAnyOrder(r1.id(), r2.id());
        // moving a receipt to another account needs a reason; an account of another fund is refused
        assertThat(code(catchThrowable(() -> Actors.as(cashier, () -> desk.assign(List.of(r1.id()), b.id(), " "))))).isEqualTo("REASON_REQUIRED");
        assertThat(code(catchThrowable(() -> Actors.as(cashier, () -> desk.assign(List.of(r1.id()), c.id(), "charity"))))).isEqualTo("FUND_MISMATCH");
        Actors.as(cashier, () -> desk.assign(List.of(r1.id()), b.id(), "Cash for the payroll account (demo)"));
        var history = Actors.as(cashier, () -> desk.assignments(r1.id()));
        assertThat(history).hasSize(2);
        assertThat(history.get(1).fromBankAccountCode()).isEqualTo(a.code());
        assertThat(history.get(1).reason()).isEqualTo("Cash for the payroll account (demo)");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM aud.audit_event WHERE action = 'RECEIPT_BANK_REASSIGNED' AND object_id = :n").param("n", r1.receiptNo())
                .query(Long.class).single()).isEqualTo(1);

        // a receipt assigned elsewhere cannot go into this deposit; the bills and coins must add up to the cash
        assertThat(code(catchThrowable(() -> Actors.as(cashier, () -> collections.deposit(a.id(), today, List.of(r1.id(), r2.id()), null)))))
                .isEqualTo("ASSIGNED_ELSEWHERE");
        assertThat(code(catchThrowable(() -> Actors.as(cashier, () -> collections.deposit(a.id(), today, List.of(r2.id()),
                List.of(new CollectionDesk.Pieces(new BigDecimal("100"), 1))))))).isEqualTo("DENOMINATIONS_MISMATCH");
        var depA = Actors.as(cashier, () -> collections.deposit(a.id(), today, List.of(r2.id()), List.of(new CollectionDesk.Pieces(new BigDecimal("200"), 2),
                new CollectionDesk.Pieces(new BigDecimal("100"), 1))));
        var depB = Actors.as(cashier, () -> collections.deposit(b.id(), today, List.of(r1.id()), null));

        var inTransit = Actors.as(cashier, () -> desk.deposits(today, today, "IN_TRANSIT", null));
        assertThat(inTransit).extracting(CollectionDesk.DepositRow::id).contains(depA.id(), depB.id());
        assertThat(Actors.as(cashier, () -> desk.deposits(today, today, "UNVALIDATED", a.id()))).extracting(CollectionDesk.DepositRow::id).containsExactly(depA.id());
        assertThat(code(catchThrowable(() -> Actors.as(cashier, () -> desk.validate(depA.id(), "VAL-1", today.minusDays(1)))))).isEqualTo("INVALID_DATE");
        var validated = Actors.as(cashier, () -> desk.validate(depA.id(), "VAL-" + sfx, today));
        assertThat(validated.validationRef()).isEqualTo("VAL-" + sfx);
        assertThat(validated.validatedOn()).isEqualTo(today);
        assertThatThrownBy(() -> Actors.as(cashier, () -> desk.validate(depA.id(), "VAL-2", today))).isInstanceOf(Errors.Conflict.class);

        // the slip: account name and full number for the depositor, cash by bill and coin, the check with bank, number and date
        var slip = Actors.as(cashier, () -> desk.slip(depA.id()));
        assertThat(slip.accountName()).isEqualTo("PCSO " + a.code());
        assertThat(slip.accountNumber()).isEqualTo("0012" + Math.abs(a.code().hashCode()));
        assertThat(slip.cash()).extracting(CollectionDesk.CountLine::pieces).containsExactly(2, 1);
        assertThat(slip.checks()).singleElement().satisfies(k -> {
            assertThat(k.checkNo()).isEqualTo("CHK-77" + sfx);
            assertThat(k.checkBank()).isEqualTo("Metrobank");
            assertThat(k.checkDate()).isEqualTo(today.minusDays(1));
            assertThat(k.receiptNo()).isEqualTo(r2.receiptNo());
        });
        assertThat(slip.totalAmount()).isEqualByComparingTo("750");
        var printed = Actors.as(cashier, () -> ctx.getBean(CollectionDeskDocuments.class).data("DEPOSIT_SLIP", depA.id().toString(), Map.of()));
        assertThat(printed).containsEntry("total", "750.00").containsEntry("validationRef", "VAL-" + sfx).containsEntry("checkCount", "1");
        assertThat(printed.get("amountInWords").toString()).containsIgnoringCase("seven hundred fifty");
        // a reader without the deposit or unmask right sees the number masked
        var reader = new IdentityFixtures(ctx).user("Desk Auditor");
        new IdentityFixtures(ctx).activeGrant(reader, "AUDITOR");
        assertThat(Actors.as(reader, () -> desk.slip(depA.id())).accountNumber()).startsWith("*");
    }

    /** TOR 10.2.3, 10.2.5, 10.2.8, 10.2.9: several charges on one payment, the acknowledgment receipt, and the summary. */
    @Test
    void summaryPerFundNatureAndTypeAndAcknowledgmentReceipts() {
        var fx = new IdentityFixtures(ctx);
        var maker = fx.user("Desk Config Maker");
        var approver = fx.user("Desk Config Approver");
        fx.activeGrant(maker, "CONFIG_MAKER");
        fx.activeGrant(approver, "CONFIG_APPROVER");
        // nature2 is a non-sales collection: its receipts are acknowledgment receipts, never mixed with sales on one order
        new ConfigTestSupport(ctx).approved(maker, approver, CollectionRules.KEY, "{\"acknowledgmentNatures\": [\"" + nature2 + "\"], \"staleCheckDays\": 180}",
                today);
        assertThat(code(catchThrowable(() -> order(nature, "100.00", nature2, "50.00")))).isEqualTo("MIXED_DOCUMENTS");
        var sale = pay(cashier, order(nature, "300.00", nature, "200.00"), null, cash("400.00"), check("100.00", "CHK-9" + sfx, today));
        var ack = pay(cashier, order(nature2, "250.00"), null, cash("250.00"));
        var printedAck = Actors.as(cashier, () -> ctx.getBean(CashDocuments.class).data("CASH_RECEIPT_BIR", ack.id().toString(), Map.of()));
        assertThat(printedAck).containsEntry("title", "ACKNOWLEDGMENT RECEIPT");
        var printedSale = Actors.as(cashier, () -> ctx.getBean(CashDocuments.class).data("CASH_RECEIPT_BIR", sale.id().toString(), Map.of()));
        assertThat(printedSale).containsEntry("title", "INVOICE");
        // the two charges of one payment each went to their nature's account
        assertThat(sale.natures()).hasSize(2);

        var s = Actors.as(treasurer, () -> desk.summary(today, today, ReportingDimensions.By.ALL));
        assertThat(s.natures()).filteredOn(n -> n.nature().equals(nature)).singleElement().satisfies(n -> {
            assertThat(n.amount()).isEqualByComparingTo("500");
            assertThat(n.receipts()).isEqualTo(1);
        });
        assertThat(s.natures()).filteredOn(n -> n.nature().equals(nature2)).singleElement().satisfies(n -> assertThat(n.amount()).isEqualByComparingTo("250"));
        var op = s.funds().stream().filter(f -> f.fundCode().equals("OPERATING")).findFirst().orElseThrow();
        assertThat(op.collected()).isEqualByComparingTo(op.cash().add(op.check()));
        assertThat(op.cash()).isGreaterThanOrEqualTo(new BigDecimal("650"));
        // per fund the natures and the types each add up to what was collected
        for (var f : s.funds()) {
            assertThat(s.natures().stream().filter(n -> n.fundCode().equals(f.fundCode())).map(CollectionDesk.NatureSummary::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)).as(f.fundCode()).isEqualByComparingTo(f.collected());
            assertThat(s.types().stream().filter(t -> t.fundCode().equals(f.fundCode())).map(CollectionDesk.TypeSummary::amount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)).as(f.fundCode()).isEqualByComparingTo(f.collected());
        }
        assertThat(s.total().collected()).isEqualByComparingTo(s.funds().stream().map(CollectionDesk.FundSummary::collected).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(s.total().deposited()).isEqualByComparingTo(s.banks().stream().map(CollectionDesk.BankSummary::amount).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertThat(op.undepositedAtEnd()).isGreaterThanOrEqualTo(new BigDecimal("750"));
        // the record of collections and deposits for any time frame (the register behind the RCD)
        var register = Actors.as(treasurer, () -> collections.register(today.minusDays(7), today));
        assertThat(register.receipts()).extracting(CollectionService.ReceiptView::receiptNo).contains(sale.receiptNo(), ack.receiptNo());
    }

    private static Throwable catchThrowable(org.assertj.core.api.ThrowableAssert.ThrowingCallable c) {
        return org.assertj.core.api.Assertions.catchThrowable(c);
    }
}
